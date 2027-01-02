import test from "node:test";
import assert from "node:assert/strict";
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT, type JWTPayload } from "jose";
import { KeycloakTokens } from "../src/lib/auth/keycloak/keycloak-tokens.ts";
import { KeycloakRefresh } from "../src/lib/auth/keycloak/keycloak-refresh.ts";
import type { RefreshClaim } from "../src/lib/auth/session/session-store.ts";

const issuer = "https://identity.example.test/realms/customer";
const keys = await generateKeyPair("RS256");
const publicKeyJwk = await exportJWK(keys.publicKey);
const verifier = new KeycloakTokens(issuer, createLocalJWKSet({ keys: [{ ...publicKeyJwk, kid: "key-1" }] }));
const identity = { issuer, subject: "subject", sid: "sid" };
const fields = { iss: issuer, aud: "member-api", azp: "storefront", sub: "subject", sid: "sid",
  typ: "Bearer", scope: "openid email" };
const signed = (payload: JWTPayload) => new SignJWT(payload).setProtectedHeader({ alg: "RS256", kid: "key-1" })
  .setIssuedAt().setExpirationTime("5m").sign(keys.privateKey);
const claim: RefreshClaim = { reference: "reference", generation: 0, claimId: "claim", identity,
  tokens: { accessToken: await signed(fields), refreshToken: "old-refresh" } };

test("固定トークンendpointの一回送信で新しい署名済みaccess/refreshを受け取る", async () => {
  let calls = 0;
  const newAccess = await signed({ ...fields, jti: "new" });
  const fetcher: typeof fetch = async (input, init) => {
    calls++;
    assert.equal(input, issuer + "/protocol/openid-connect/token");
    assert.ok(init);
    assert.equal(init.method, "POST");
    assert.equal(init.redirect, "error");
    assert.equal(new URLSearchParams(init.body as URLSearchParams).get("refresh_token"), "old-refresh");
    return Response.json({ token_type: "Bearer", access_token: newAccess, refresh_token: "new-refresh" });
  };
  const result = await new KeycloakRefresh(issuer, "test-secret", verifier, fetcher).refresh(claim);
  assert.equal(calls, 1);
  assert.equal(result.tokens.accessToken, newAccess);
  assert.equal(result.tokens.refreshToken, "new-refresh");
});

test("refresh応答のissuer・audience・client・主体・scope拡大・旧refresh再利用を拒否する", async () => {
  for (const payload of [
    { ...fields, iss: "https://wrong.example.test/realms/customer" },
    { ...fields, aud: "other-api" }, { ...fields, aud: ["member-api", "other-api"] }, { ...fields, azp: "other-client" },
    { ...fields, sub: "other-subject" }, { ...fields, sid: "other-sid" },
    { ...fields, scope: "openid email privileged" }, { ...fields, scope: "openid" },
    { ...fields, typ: "ID" },
  ]) {
    const access_token = await signed(payload);
    const provider = new KeycloakRefresh(issuer, "test-secret", verifier,
      async () => Response.json({ token_type: "Bearer", access_token, refresh_token: "new-refresh" }));
    await assert.rejects(provider.refresh(claim));
  }
  await assert.rejects(new KeycloakRefresh(issuer, "test-secret", verifier, async () =>
    Response.json({ token_type: "Bearer", access_token: await signed(fields), refresh_token: "old-refresh" })).refresh(claim));
});

test("更新時は署名済みaccess tokenの会員API単一audienceだけを受け入れる", async () => {
  for (const aud of ["member-api", ["member-api"]]) {
    const access_token = await signed({ ...fields, aud });
    const refreshed = await verifier.verifyRefresh({ access_token, refresh_token: "new-refresh" }, claim);
    assert.equal(refreshed.tokens.accessToken, access_token);
  }
  for (const aud of [["member-api", "account"], ["member-api", "member-internal"],
    ["account", "member-api"], ["member-api", "member-api"]]) {
    const access_token = await signed({ ...fields, aud });
    const legacyClaim = { ...claim, tokens: { ...claim.tokens, accessToken: await signed({ ...fields, aud }) } };
    await assert.rejects(verifier.verifyRefresh({ access_token, refresh_token: "new-refresh" }, legacyClaim),
      /Invalid customer access token audience/);
  }
});

test("通信失敗や拒否時に旧refreshを自動再送しない", async () => {
  let calls = 0;
  const provider = new KeycloakRefresh(issuer, "test-secret", verifier, async () => {
    calls++;
    throw new Error("response lost");
  });
  await assert.rejects(provider.refresh(claim));
  assert.equal(calls, 1);
  const rejected = new KeycloakRefresh(issuer, "test-secret", verifier,
    async () => Response.json({ error: "invalid_grant" }, { status: 400 }));
  await assert.rejects(rejected.refresh(claim));
});

test("保存した発行元が設定と異なると更新トークンを送信しない", async () => {
  let calls = 0;
  const provider = new KeycloakRefresh(issuer, "test-secret", verifier, async () => {
    calls++;
    throw new Error("unexpected request");
  });
  await assert.rejects(provider.refresh({ ...claim, identity: { ...identity, issuer: issuer + "/" } }),
    /Unexpected refresh issuer/);
  assert.equal(calls, 0);
});

test("更新時に署名が正しくても発行時刻が不正なアクセストークンを拒否する", async () => {
  const now = Math.floor(Date.now() / 1000);
  for (const iat of [now + 60, now + 300, now + 301, now - 0.5, 0, String(now)]) {
    const access_token = await new SignJWT({ ...fields, iat, exp: now + 300 } as JWTPayload)
      .setProtectedHeader({ alg: "RS256", kid: "key-1" }).sign(keys.privateKey);
    await assert.rejects(verifier.verifyRefresh({ access_token, refresh_token: "new-refresh" }, claim));
  }
});
