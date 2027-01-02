import test from "node:test";
import assert from "node:assert/strict";
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT, type JWTPayload } from "jose";
import { customerIssuer, KeycloakTokens } from "../src/lib/auth/keycloak/keycloak-tokens.ts";
import { authOrigin, createAuthConfig } from "../src/lib/auth/authjs/auth-config.ts";
import { SessionStore, type SessionDatabase, type SessionQuery } from "../src/lib/auth/session/session-store.ts";
import { TokenVault } from "../src/lib/auth/session/token-vault.ts";
import { randomBytes } from "node:crypto";
import type { Account } from "next-auth";

const issuer = "https://identity.example.test/realms/customer";
const keys = await generateKeyPair("RS256");
const publicKeyJwk = await exportJWK(keys.publicKey);
const verifier = new KeycloakTokens(issuer, createLocalJWKSet({ keys: [{ ...publicKeyJwk, kid: "key-1" }] }));
const base = { iss: issuer, sub: "subject", azp: "storefront", sid: "session" };
const idFields = { ...base, auth_time: Math.floor(Date.now() / 1000) - 30, typ: "ID", aud: "storefront", email_verified: true, email: "customer@example.test" };
const accessFields = { ...base, typ: "Bearer", aud: "member-api", scope: "openid email" };
async function signed(fields: JWTPayload) {
  return new SignJWT(fields).setProtectedHeader({ alg: "RS256", kid: "key-1" })
    .setIssuedAt().setExpirationTime("5m").sign(keys.privateKey);
}
async function account(idTokenPayload: JWTPayload = idFields,
    accessTokenPayload: JWTPayload = accessFields): Promise<Account> {
  return { provider: "keycloak", providerAccountId: "subject", type: "oidc",
    id_token: await signed(idTokenPayload), access_token: await signed(accessTokenPayload), refresh_token: "test-refresh" };
}

test("顧客Realmの確認済みメール、認証主体と対象APIの署名済みトークンだけを受け入れる", async () => {
  const actual = await verifier.verifyLogin(await account());
  assert.deepEqual({ ...actual.identity, issuedAt: undefined }, { issuer, subject: "subject", sid: "session", authenticatedAt: idFields.auth_time, issuedAt: undefined });
  assert.ok(Number.isSafeInteger(actual.identity.issuedAt));
  for (const fields of [
    { ...idFields, auth_time: undefined }, { ...idFields, auth_time: idFields.auth_time + 3600 },
    { ...idFields, email_verified: false }, { ...idFields, email_verified: "true" },
    { ...idFields, iss: "https://identity.example.test/realms/staff" },
    { ...idFields, aud: "other-client" }, { ...idFields, typ: "Bearer" },
  ]) await assert.rejects(verifier.verifyLogin(await account(fields)));
  for (const fields of [
    { ...accessFields, aud: "other-api" }, { ...accessFields, azp: "other-client" },
    { ...accessFields, typ: "ID" }, { ...accessFields, sub: "other-subject" },
    { ...accessFields, sid: "other-session" }, { ...accessFields, iss: "https://evil.example.test/realms/customer" },
  ]) await assert.rejects(verifier.verifyLogin(await account(idFields, fields)));
  const missing = { ...await account(), refresh_token: undefined };
  await assert.rejects(verifier.verifyLogin(missing));
});

test("ログイン時は署名済みaccess tokenの会員API単一audienceだけを受け入れる", async () => {
  for (const aud of ["member-api", ["member-api"]]) {
    const login = await account(idFields, { ...accessFields, aud });
    assert.equal((await verifier.verifyLogin(login)).tokens.accessToken, login.access_token);
  }
  for (const aud of [["member-api", "account"], ["member-api", "member-internal"],
    ["account", "member-api"], ["member-api", "member-api"]]) {
    await assert.rejects(verifier.verifyLogin(await account(idFields, { ...accessFields, aud })),
      /Invalid customer access token audience/);
  }
});

test("固定された顧客RealmとBFF origin以外の設定を拒否する", () => {
  assert.equal(customerIssuer(issuer), issuer);
  assert.equal(customerIssuer("http://127.0.0.1:8080/realms/customer"), "http://127.0.0.1:8080/realms/customer");
  for (const url of ["https://example.test/realms/staff", "http://example.test/realms/customer",
    "https://example.test/realms/customer?x=y", "https://u:p@example.test/realms/customer"]) {
    assert.throws(() => customerIssuer(url));
  }
  assert.equal(authOrigin("https://storefront.example.test"), "https://storefront.example.test");
  assert.throws(() => authOrigin("https://storefront.example.test/other"));
  assert.throws(() => authOrigin("http://storefront.example.test"));
});

test("JWTは固定参照だけ、セッション応答は期限だけ、更新入力と外部リダイレクトを無視する", async () => {
  const database: SessionDatabase = { async query<Row>(sql: string) { return sql.includes("INSERT INTO auth_sessions") ? [{ inserted: true }] as Row[] : []; },
    async transaction<T>(work: (connection: SessionQuery) => Promise<T>) { return work(database); } };
  const store = new SessionStore(database, new TokenVault("v1", new Map([["v1", randomBytes(32)]])));
  const config = createAuthConfig({ issuer, origin: "https://storefront.example.test",
    clientSecret: "test-client", cookieSecret: "test-cookie" }, store, verifier);
  const callbacks = config.callbacks!;
  const result = await callbacks.jwt!({ token: { name: "name", email: "customer@example.test", sub: "subject" },
    account: await account(), user: { id: "subject" } });
  assert.ok(result);
  assert.deepEqual(Object.keys(result), ["reference"]);
  assert.match(String(result.reference), /^[A-Za-z0-9_-]{43}$/);
  assert.equal(await callbacks.jwt!({ token: result, session: { accessToken: "client-injected" },
    user: { id: "subject" }, account: null, trigger: "update" }), null);
  const expires = new Date().toISOString();
  const session = { expires, user: { id: "subject", email: "customer@example.test", emailVerified: null } };
  // Auth.js ベータ版の型は有効期限に Date と string の交差型を要求する。
  const jwtSession = { ...session, sessionToken: "secret", userId: "subject" } as unknown as Parameters<NonNullable<typeof callbacks.session>>[0]["session"];
  assert.deepEqual(await callbacks.session!({ session: jwtSession,
    token: { reference: result.reference, accessToken: "secret" }, user: { id: "subject", email: "customer@example.test", emailVerified: null },
    newSession: {}, trigger: "update" }), { expires });
  assert.equal(await callbacks.redirect!({ url: "https://evil.example.test/", baseUrl: "https://evil.example.test" }),
    "https://storefront.example.test");
});

test("初回認証で署名が正しくても未来・期限以降・整数でない発行時刻を拒否する", async () => {
  const now = Math.floor(Date.now() / 1000);
  const login = await account();
  for (const iat of [now + 60, now + 4, now + 5, now - 0.5, 0, String(now)]) {
    const exp = iat === now + 4 || iat === now + 5 ? now + 4 : now + 300;
    const access_token = await new SignJWT({ ...accessFields, iat, exp } as JWTPayload)
      .setProtectedHeader({ alg: "RS256", kid: "key-1" }).sign(keys.privateKey);
    await assert.rejects(verifier.verifyLogin({ ...login, access_token }));
  }
});
