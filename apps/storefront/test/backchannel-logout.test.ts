import test from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT, type JWTPayload } from "jose";
import { KeycloakTokens, LOGOUT_EVENT } from "../src/lib/auth/keycloak/keycloak-tokens.ts";
import { backchannelLogout } from "../src/lib/auth/keycloak/backchannel-logout.ts";
import { SessionStore, type SessionDatabase, type SessionQuery } from "../src/lib/auth/session/session-store.ts";
import { TokenVault } from "../src/lib/auth/session/token-vault.ts";

const issuer = "https://identity.example.test/realms/customer";
const keys = await generateKeyPair("RS256");
const otherKeys = await generateKeyPair("RS256");
const publicKey = await exportJWK(keys.publicKey);
const verifier = new KeycloakTokens(issuer, createLocalJWKSet({ keys: [{ ...publicKey, kid: "key-1" }] }));
const now = Math.floor(Date.now() / 1000);
const base = { iss: issuer, aud: "storefront", jti: "logout-1", iat: now, exp: now + 120,
  events: { [LOGOUT_EVENT]: {} } };
async function signed(fields: JWTPayload, wrongKey = false) {
  return new SignJWT(fields).setProtectedHeader({ alg: "RS256", kid: "key-1" })
    .sign(wrongKey ? otherKeys.privateKey : keys.privateKey);
}
const form = (token: string) => new Request("https://store.example.test/api/auth/backchannel-logout",
  { method: "POST", body: new URLSearchParams({ logout_token: token }) });
const store = (database: SessionDatabase) => new SessionStore(database,
  new TokenVault("v1", new Map([["v1", randomBytes(32)]])));

test("有効なsidとsub、およびsubのみの署名済みイベントを検証する", async () => {
  for (const fields of [{ ...base, sid: "sid", sub: "subject" }, { ...base, sub: "subject" }]) {
    const event = await verifier.verifyLogout(await signed(fields));
    assert.equal(event.sid, "sid" in fields ? "sid" : undefined);
    assert.equal(event.issuer, issuer);
    assert.equal(event.subject, "subject");
    assert.equal(event.jti, base.jti);
  }
});

test("誤署名・issuer・audience・欠落・nonce・期限違反を拒否する", async () => {
  for (const fields of [
    { ...base }, { ...base, sid: "sid", iss: "https://identity.example.test/realms/staff" },
    { ...base, sid: "sid", aud: "member-api" }, { ...base, sid: "sid", nonce: null },
    { ...base, sid: "sid", events: {} }, { ...base, sid: "sid", jti: undefined },
    { ...base, sid: "sid", iat: now + 60 }, { ...base, sid: "sid", exp: now - 60 },
    { ...base, sid: "sid", exp: undefined }, { ...base, sid: 123, sub: "subject" },
  ]) await assert.rejects(verifier.verifyLogout(await signed(fields)));
  await assert.rejects(verifier.verifyLogout(await signed({ ...base, sid: "sid" }, true)));
});

test("妥当なフォームはDB永続化成功時のみ200、障害は503、無効入力は400", async () => {
  let commits = 0;
  let outage = false;
  const databaseMock: SessionDatabase = {
    async query() { return []; },
    async transaction<T>(work: (connection: SessionQuery) => Promise<T>) {
      if (outage) throw new Error("DB unavailable");
      const result = await work(databaseMock);
      commits++;
      return result;
    },
  };
  const token = await signed({ ...base, sid: "sid" });
  assert.equal((await backchannelLogout(form(token), verifier, store(databaseMock))).status, 200);
  assert.equal(commits, 1);
  outage = true;
  assert.equal((await backchannelLogout(form(token), verifier, store(databaseMock))).status, 503);
  for (const request of [
    form("invalid"),
    form(await signed({ ...base, sid: "sid", events: {} })),
    new Request("https://store.example.test/api/auth/backchannel-logout", { method: "POST", body: "logout_token=x" }),
    new Request("https://store.example.test/api/auth/backchannel-logout", { method: "POST",
      body: new URLSearchParams([["logout_token", token], ["logout_token", token]]) }),
    form("x".repeat(20_000)),
  ]) assert.equal((await backchannelLogout(request, verifier, store(databaseMock))).status, 400);
  assert.equal(commits, 1);
});
