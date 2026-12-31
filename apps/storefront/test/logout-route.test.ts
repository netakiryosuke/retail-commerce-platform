import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import test from "node:test";
import { POST, runtime } from "../src/app/api/auth/backchannel-logout/route.ts";

test("認証設定不足は詳細を伏せて503を返し、設定後に再初期化して不正入力を拒否する", async () => {
  assert.equal(runtime, "nodejs");
  const request = () => new Request("https://example.test/api/auth/backchannel-logout", {
    method: "POST", body: new URLSearchParams({ logout_token: "invalid" }),
  });
  delete process.env.STOREFRONT_KEYCLOAK_ISSUER;
  process.env.STOREFRONT_AUTH_DATABASE_URL = "postgres://127.0.0.1:1/storefront_auth";
  process.env.STOREFRONT_AUTH_TOKEN_KEY = randomBytes(32).toString("base64url");
  for (const status of [503, 400]) {
    const response = await POST(request());
    assert.equal(response.status, status);
    assert.equal(response.headers.get("cache-control"), "no-store");
    assert.equal(await response.text(), "");
    process.env.STOREFRONT_KEYCLOAK_ISSUER = "https://identity.example.test/realms/customer";
  }
});
