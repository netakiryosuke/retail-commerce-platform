import test from "node:test";
import assert from "node:assert/strict";
import { staffAuthOrigin, staffCookiePolicy, staffOidcPolicy, staffLogoutLocation } from "../src/lib/auth/staff-auth-boundary.ts";

const origin = "https://member-admin.example.test";
const issuer = "https://identity.example.test/realms/staff";

test("スタッフ専用cookie名とホスト限定属性を使用する", () => {
  const production = staffCookiePolicy(origin);
  assert.equal(production.sessionToken.name, "__Host-member-admin.session-token");
  assert.equal(production.csrfToken.name, "__Host-member-admin.csrf-token");
  for (const cookie of Object.values(production)) {
    assert.match(cookie.name, /^__Host-member-admin\./);
    assert.deepEqual(cookie.options, { httpOnly: true, sameSite: "lax", path: "/", secure: true });
  }
  assert.equal(new Set(Object.values(production).map(cookie => cookie.name)).size, 6);
  assert.equal(staffCookiePolicy("http://localhost:3002").sessionToken.name, "member-admin.session-token");
  assert.equal(staffCookiePolicy("http://localhost:3002").sessionToken.options.secure, false);
});

test("originはHTTPS固定で資格情報や任意のpathを許容しない", () => {
  assert.equal(staffAuthOrigin(origin), origin);
  for (const value of [
    "http://member-admin.example.test", origin + "/private", origin + "?next=/",
    origin + "#test", "https://user:password@member-admin.example.test",
  ]) assert.throws(() => staffAuthOrigin(value));
});

test("OIDCは専用client、固定redirect、PKCE・state・nonce、MFA要求を指定する", () => {
  assert.deepEqual(staffOidcPolicy(issuer, origin), {
    issuer, clientId: "member-admin", redirectUri: origin + "/api/auth/callback/keycloak",
    checks: ["pkce", "state", "nonce"], authorization: { scope: "openid", acr_values: "2", prompt: "login" },
  });
  assert.throws(() => staffOidcPolicy("https://identity.example.test/realms/customer", origin));
});

test("SSO終了先は固定staff Realmと登録済み戻り先だけを使用しtokenをURLに載せない", () => {
  const target = new URL(staffLogoutLocation(issuer, origin));
  assert.equal(target.origin + target.pathname, issuer + "/protocol/openid-connect/logout");
  assert.deepEqual([...target.searchParams.entries()], [
    ["client_id", "member-admin"], ["post_logout_redirect_uri", origin + "/"],
  ]);
  assert.throws(() => staffLogoutLocation("https://identity.example.test/realms/customer", origin));
});
