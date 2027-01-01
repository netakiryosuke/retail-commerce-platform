import test from "node:test";
import assert from "node:assert/strict";
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT, type JWTPayload } from "jose";
import { StaffKeycloakRefresh } from "../src/lib/auth/keycloak/staff-keycloak-refresh.ts";
import { StaffKeycloakTokens } from "../src/lib/auth/keycloak/staff-tokens.ts";
import type { RefreshClaim } from "../src/lib/auth/session/session-store.ts";

const issuer = "https://identity.example.test/realms/staff";
const clock = new Date("2027-01-01T00:00:00Z");
const now = Math.floor(clock.getTime() / 1000);
const keys = await generateKeyPair("RS256");
const otherKeys = await generateKeyPair("RS256");
const publicJwk = await exportJWK(keys.publicKey);
const verifier = new StaffKeycloakTokens(issuer,
  createLocalJWKSet({ keys: [{ ...publicJwk, kid: "staff-key" }] }), () => clock);
const fields = {
  iss: issuer, sub: "subject", sid: "sid", azp: "member-admin", aud: "member-admin-api", typ: "Bearer",
  auth_time: now - 320, iat: now - 1, exp: now + 300, acr: "2", amr: ["pwd", "otp"], scope: "openid",
  resource_access: { "member-admin-api": { roles: ["search", "detail"] } },
};
const signed = (payload: JWTPayload) =>
  new SignJWT(payload).setProtectedHeader({ alg: "RS256", kid: "staff-key" }).sign(keys.privateKey);
const claim: RefreshClaim = {
  reference: "fixture-reference", claimId: "fixture-claim", generation: 0,
  identity: { issuer, subject: "subject", sid: "sid" },
  tokens: { accessToken: await signed({ ...fields, iat: now - 310, exp: now - 10 }), refreshToken: "old-refresh" },
};
const access = await signed(fields);
const id = await signed({ ...fields, aud: "member-admin", typ: "ID" });
const response = { token_type: "Bearer", access_token: access, refresh_token: "new-refresh" };

test("期限切れの旧accessから認証時刻を維持し専用endpointに一回だけ更新を送信する", async () => {
  // Given
  let calls = 0;
  const fetcher: typeof fetch = async (input, init) => {
    calls++;
    assert.equal(input, issuer + "/protocol/openid-connect/token");
    assert.equal(init?.method, "POST");
    assert.equal(init?.redirect, "error");
    assert.equal(init?.cache, "no-store");
    assert.ok(init?.signal instanceof AbortSignal);
    const authorization = new Headers(init?.headers).get("Authorization");
    assert.equal(authorization, "Basic " + Buffer.from("member-admin:fixture%3A+%2B%26%E6%97%A5", "utf8").toString("base64"));
    assert.deepEqual(Object.fromEntries(init?.body as URLSearchParams), {
      grant_type: "refresh_token", refresh_token: "old-refresh",
    });
    return Response.json({ ...response, id_token: id });
  };
  const provider = new StaffKeycloakRefresh(issuer, "fixture: +&日", verifier, fetcher);

  // When
  const result = await provider.refresh(claim);

  // Then
  assert.equal(calls, 1);
  assert.deepEqual(result, {
    tokens: { accessToken: access, refreshToken: "new-refresh", idToken: id },
    accessExpiry: new Date(fields.exp * 1000),
  });
});

test("設定と異なる保存issuerや不整合の旧accessは外部送信前に拒否する", async () => {
  // Given
  let calls = 0;
  const provider = new StaffKeycloakRefresh(issuer, "fixture-secret", verifier, async () => {
    calls++;
    return Response.json(response);
  });
  const invalid = [
    { ...claim, identity: { ...claim.identity, issuer: issuer + "/" } },
    { ...claim, tokens: { ...claim.tokens, accessToken: await signed({ ...fields, auth_time: undefined }) } },
    { ...claim, tokens: { ...claim.tokens, accessToken: await signed({ ...fields, sub: "different" }) } },
  ];

  // When / Then
  for (const input of invalid) await assert.rejects(provider.refresh(input), /fresh authentication required/);
  assert.equal(calls, 0);
});

test("新accessの署名・本人・sid・認証時刻・MFA・専用audienceや権限を検証する", async () => {
  // Given
  const invalid = await Promise.all([
    { iss: "https://identity.example.test/realms/customer" }, { sub: "different" }, { sid: "different" },
    { auth_time: now - 321 }, { auth_time: now - 319 }, { auth_time: undefined },
    { acr: "1" }, { amr: ["pwd"] }, { azp: "ec-admin" }, { aud: "member-api" },
    { aud: ["member-admin-api", "ec-admin-api"] }, { exp: now }, { resource_access: {} },
    { iat: now + 60 }, { typ: "ID" },
  ].map(changes => signed({ ...fields, ...changes })));
  invalid.push(await new SignJWT(fields).setProtectedHeader({ alg: "RS256", kid: "staff-key" }).sign(otherKeys.privateKey));

  // When / Then
  for (const access_token of invalid) {
    const provider = new StaffKeycloakRefresh(issuer, "fixture-secret", verifier,
      async () => Response.json({ ...response, access_token }));
    await assert.rejects(provider.refresh(claim), /fresh authentication required/);
  }
});

test("新IDがない応答を許容し、存在するIDの署名済み認証情報も照合する", async () => {
  // Given
  const valid = new StaffKeycloakRefresh(issuer, "fixture-secret", verifier, async () => Response.json(response));
  const invalid = await Promise.all([
    { sub: "different" }, { sid: "different" }, { auth_time: now - 319 }, { amr: ["pwd"] },
    { aud: "ec-admin" }, { azp: "ec-admin" },
  ].map(changes => signed({ ...fields, aud: "member-admin", typ: "ID", ...changes })));

  // When / Then
  assert.deepEqual((await valid.refresh(claim)).tokens, { accessToken: access, refreshToken: "new-refresh" });
  for (const id_token of invalid) {
    const provider = new StaffKeycloakRefresh(issuer, "fixture-secret", verifier,
      async () => Response.json({ ...response, id_token }));
    await assert.rejects(provider.refresh(claim), /fresh authentication required/);
  }
});

test("不正な応答形式や旧refreshの再利用を拒否する", async () => {
  // Given
  const invalid = [
    null, [], { ...response, token_type: "Other" }, { ...response, access_token: "" },
    { ...response, refresh_token: undefined }, { ...response, refresh_token: "" },
    { ...response, refresh_token: "old-refresh" }, { ...response, id_token: null }, { ...response, id_token: "" },
  ];

  // When / Then
  for (const value of invalid) {
    const provider = new StaffKeycloakRefresh(issuer, "fixture-secret", verifier, async () => Response.json(value));
    await assert.rejects(provider.refresh(claim), /fresh authentication required/);
  }
});

test("応答喪失・HTTP拒否・JSON不正時に旧refreshを自動再送せず秘密を例外に含めない", async () => {
  // Given
  const failures: Array<() => Response> = [
    () => { throw new Error("fixture-secret old-refresh"); },
    () => Response.json({ error: "old-refresh" }, { status: 400 }),
    () => new Response("not-json fixture-secret"),
  ];

  // When / Then
  for (const failure of failures) {
    let calls = 0;
    const provider = new StaffKeycloakRefresh(issuer, "fixture-secret", verifier, async () => {
      calls++;
      return failure();
    });
    await assert.rejects(provider.refresh(claim), error =>
      error instanceof Error && error.message === "Member-admin refresh failed; fresh authentication required" &&
      error.cause === undefined);
    assert.equal(calls, 1);
  }
});
