import test from "node:test";
import assert from "node:assert/strict";
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT, type JWTPayload } from "jose";
import { StaffKeycloakTokens } from "../src/lib/auth/keycloak/staff-tokens.ts";

const issuer = "https://identity.example.test/realms/staff";
const clock = new Date("2027-01-01T00:00:00Z");
const now = Math.floor(clock.getTime() / 1000);
const signingKeys = await generateKeyPair("RS256");
const untrustedKeys = await generateKeyPair("RS256");
const publicJwk = await exportJWK(signingKeys.publicKey);
const verifier = new StaffKeycloakTokens(issuer,
  createLocalJWKSet({ keys: [{ ...publicJwk, kid: "staff-key" }] }), () => clock);
const base = {
  iss: issuer, sub: "staff-subject", sid: "staff-session", azp: "member-admin",
  auth_time: now - 30, iat: now - 10, exp: now + 120, acr: "2", amr: ["pwd", "otp"],
};
const idFields = { ...base, aud: "member-admin", typ: "ID" };
const accessFields = {
  ...base, aud: "member-admin-api", typ: "Bearer", scope: "openid",
  resource_access: { "member-admin-api": { roles: ["detail", "search"] }, "ec-admin-api": { roles: ["ship"] } },
};

async function signed(fields: JWTPayload) {
  return new SignJWT(fields).setProtectedHeader({ alg: "RS256", kid: "staff-key" }).sign(signingKeys.privateKey);
}

async function account(id: JWTPayload = idFields, access: JWTPayload = accessFields) {
  return { id_token: await signed(id), access_token: await signed(access), refresh_token: "opaque-refresh-fixture" };
}

test("専用staff Realmの署名済みMFAログインからサーバー内部の主体・権限だけを取得する", async () => {
  const login = await account();
  const identity = await verifier.verifyLogin(login);
  assert.deepEqual(identity, {
    issuer, subject: "staff-subject", sid: "staff-session", authenticatedAt: base.auth_time,
    issuedAt: base.iat, roles: ["search", "detail"], accessExpiry: new Date(base.exp * 1000),
  });
  const serialized = JSON.stringify(identity);
  assert.ok(!serialized.includes(login.id_token));
  assert.ok(!serialized.includes(login.access_token));
  assert.ok(!serialized.includes(login.refresh_token));
});

test("セッション作成に使う発行時刻は検証済みID tokenの値を採用する", async () => {
  const login = await account({ ...idFields, iat: now - 20 });
  assert.equal((await verifier.verifyLogin(login)).issuedAt, now - 20);
  assert.equal((await verifier.verifyAccessToken(login.access_token)).issuedAt, base.iat);
});

test("署名が正しくても顧客Realm・EC管理client・他API audience・混在audienceを拒否する", async () => {
  for (const fields of [
    { ...idFields, iss: "https://identity.example.test/realms/customer" },
    { ...idFields, azp: "ec-admin" },
    { ...idFields, aud: "ec-admin" },
    { ...idFields, aud: ["member-admin", "ec-admin"] },
    { ...idFields, typ: "Bearer" },
  ]) {
    await assert.rejects(verifier.verifyLogin(await account(fields)));
  }
  for (const fields of [
    { ...accessFields, iss: "https://identity.example.test/realms/customer" },
    { ...accessFields, iss: "https://other.example.test/realms/staff" },
    { ...accessFields, azp: "ec-admin" },
    { ...accessFields, aud: "member-api" },
    { ...accessFields, aud: "ec-admin-api" },
    { ...accessFields, aud: ["member-admin-api", "ec-admin-api"] },
    { ...accessFields, typ: "ID" },
  ]) {
    await assert.rejects(verifier.verifyAccessToken(await signed(fields)));
  }
});

test("acrと実MFAのamrがID・accessの両方に揃わないログインを拒否する", async () => {
  const weak = [
    { acr: undefined }, { acr: "1" }, { acr: 2 }, { amr: undefined },
    { amr: "pwd otp" }, { amr: ["pwd"] }, { amr: ["otp"] }, { amr: ["mfa"] },
    { amr: ["pwd", "otp", 2] },
  ];
  for (const claims of weak) {
    await assert.rejects(verifier.verifyLogin(await account({ ...idFields, ...claims })));
    await assert.rejects(verifier.verifyLogin(await account(idFields, { ...accessFields, ...claims })));
  }
});

test("auth_time・subject・sidの不一致や欠落、期限切れ、未来の発行時刻を拒否する", async () => {
  for (const claims of [
    { auth_time: undefined }, { auth_time: now + 10 }, { auth_time: now - 31 },
    { sid: undefined }, { sid: "other-session" }, { sub: "other-subject" },
    { iat: now + 100 }, { iat: now - 0.5 }, { exp: now }, { nbf: now + 30 },
  ]) {
    await assert.rejects(verifier.verifyLogin(await account(idFields, { ...accessFields, ...claims })));
  }
  const login = await account();
  await assert.rejects(verifier.verifyLogin({ ...login, refresh_token: undefined }));
});

test("会員管理API専用ロールがないtokenはEC管理やRealm全体のroleでは代替できない", async () => {
  for (const claims of [
    { resource_access: undefined },
    { resource_access: { "ec-admin-api": { roles: ["search", "detail"] } } },
    { resource_access: {}, realm_access: { roles: ["search", "detail"] } },
    { resource_access: { "member-admin-api": { roles: ["other"] } } },
    { resource_access: { "member-admin-api": { roles: ["search", 1] } } },
    { scope: undefined },
  ]) {
    await assert.rejects(verifier.verifyAccessToken(await signed({ ...accessFields, ...claims })));
  }
});

test("信頼済みJWKS以外の署名を拒否する", async () => {
  const token = await new SignJWT(accessFields).setProtectedHeader({ alg: "RS256", kid: "staff-key" })
    .sign(untrustedKeys.privateKey);
  await assert.rejects(verifier.verifyAccessToken(token));
});

test("署名済みの専用client向けback-channel logoutはsidまたはsubを返す", async () => {
  const fields = { iss: issuer, aud: "member-admin", iat: now - 10, exp: now + 120, jti: "logout-event",
    events: { "http://schemas.openid.net/event/backchannel-logout": {} } };
  assert.deepEqual(await verifier.verifyLogout(await signed({ ...fields, sid: "staff-session" })), {
    issuer, issuedAt: fields.iat, expiresAt: fields.exp, jti: fields.jti, sid: "staff-session", subject: undefined,
  });
  assert.equal((await verifier.verifyLogout(await signed({ ...fields, sub: "staff-subject" }))).subject, "staff-subject");
});

test("他client・顧客Realm・主体欠落・nonce付き・不正なlogout eventを拒否する", async () => {
  const valid = { iss: issuer, aud: "member-admin", iat: now - 10, exp: now + 120,
    jti: "logout-event", sid: "staff-session", events: { "http://schemas.openid.net/event/backchannel-logout": {} } };
  for (const fields of [
    { ...valid, iss: "https://identity.example.test/realms/customer" },
    { ...valid, aud: "ec-admin" }, { ...valid, aud: ["member-admin", "ec-admin"] },
    { ...valid, sid: undefined }, { ...valid, sid: " " }, { ...valid, nonce: "not-logout" },
    { ...valid, events: {} }, { ...valid, events: { "http://schemas.openid.net/event/backchannel-logout": true } },
    { ...valid, iat: now - 360 },
  ]) {
    await assert.rejects(verifier.verifyLogout(await signed(fields)));
  }
});
