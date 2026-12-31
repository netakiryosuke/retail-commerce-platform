import test from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { encode } from "next-auth/jwt";
import { SessionStore, type SessionDatabase } from "../src/lib/auth/session/session-store.ts";
import { TokenVault, newSessionReference } from "../src/lib/auth/session/token-vault.ts";
import { customerLogout } from "../src/lib/auth/authjs/customer-logout.ts";
import { sessionCookieName, sessionReference } from "../src/lib/auth/authjs/session-cookie.ts";

const configuration = { origin: "https://storefront.example.test", issuer: "https://identity.example.test/realms/customer",
  cookieSecret: randomBytes(32).toString("base64url") };
const reference = newSessionReference();
const name = sessionCookieName(configuration.origin);
const cookie = await encode({ token: { reference }, salt: name, secret: configuration.cookieSecret });
const request = (origin = configuration.origin, cookieValue = cookie) => new Request(configuration.origin + "/api/auth/signout",
  { method: "POST", headers: { Origin: origin, Cookie: name + "=" + cookieValue } });

test("同一originのPOSTだけが永続失効後Cookieを削除し、固定IdPのSSOログアウトへ進む", async () => {
  let operations = 0;
  const database: SessionDatabase = {
    async query() { operations++; return []; },
    async transaction() { throw new Error("Unexpected transaction"); },
  };
  const store = new SessionStore(database, new TokenVault("v1", new Map([["v1", randomBytes(32)]])));
  assert.equal((await customerLogout(request("https://evil.example.test"), configuration, store)).status, 403);
  assert.equal((await customerLogout(request(configuration.origin, "invalid"), configuration, store)).status, 401);
  assert.equal(operations, 0);
  const response = await customerLogout(request(), configuration, store);
  assert.equal(operations, 1);
  assert.equal(response.status, 303);
  const cleared = response.headers.get("set-cookie");
  assert.ok(cleared?.includes("Max-Age=0") && cleared.includes("HttpOnly") && cleared.includes("Secure") && cleared.includes("SameSite=Lax"));
  const target = new URL(response.headers.get("location")!);
  assert.equal(target.origin, "https://identity.example.test");
  assert.equal(target.searchParams.get("client_id"), "storefront");
  assert.equal(target.searchParams.get("post_logout_redirect_uri"), configuration.origin + "/");
  assert.equal(target.searchParams.has("id_token_hint"), false);
  assert.equal(target.href.includes(reference), false);
});

test("DB障害のlogoutは503でCookieを消さず、Authorizationの偽の参照も受け取らない", async () => {
  const database: SessionDatabase = {
    async query() { throw new Error("DB unavailable"); },
    async transaction() { throw new Error("DB unavailable"); },
  };
  const store = new SessionStore(database, new TokenVault("v1", new Map([["v1", randomBytes(32)]])));
  const response = await customerLogout(request(), configuration, store);
  assert.equal(response.status, 503);
  assert.equal(response.headers.has("set-cookie"), false);
  assert.equal(response.headers.has("location"), false);
  assert.equal(await sessionReference(new Request(configuration.origin, {
    headers: { Authorization: "Bearer " + cookie },
  }), configuration.origin, configuration.cookieSecret), null);
});

test("重複・分割・異なる鍵のCookieを失効対象として採用しない", async () => {
  for (const value of [cookie + "; " + name + "=" + cookie, cookie + "; " + name + ".0=x"]) {
    assert.equal(await sessionReference(request(configuration.origin, value), configuration.origin,
      configuration.cookieSecret), null);
  }
  assert.equal(await sessionReference(request(), configuration.origin, "other-key"), null);
});
