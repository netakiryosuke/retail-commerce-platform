import test from "node:test";
import assert from "node:assert/strict";
import { createCipheriv, randomBytes } from "node:crypto";
import { StaffTokenVault, newSessionReference, referenceHash } from "../src/lib/auth/session/token-vault.ts";

const tokens = { accessToken: "sample-access", refreshToken: "sample-refresh", idToken: "sample-id" };
const key = randomBytes(32);
const vault = new StaffTokenVault("v1", new Map([["v1", key]]));
const hash = referenceHash(newSessionReference());

test("暗号文は会員管理専用AAD・参照・世代・鍵版に結合する", () => {
  const encrypted = vault.encrypt(hash, 0, tokens);
  assert.deepEqual(vault.decrypt(hash, 0, encrypted), tokens);
  assert.notEqual(vault.encrypt(hash, 0, tokens).ciphertext, encrypted.ciphertext);
  assert.throws(() => vault.decrypt(hash, 1, encrypted));
  assert.throws(() => vault.decrypt(referenceHash(newSessionReference()), 0, encrypted));
  assert.throws(() => vault.decrypt(hash, 0, { ...encrypted, keyId: "unknown" }));
  const bytes = Buffer.from(encrypted.ciphertext, "base64url");
  bytes[bytes.length - 1] ^= 1;
  assert.throws(() => vault.decrypt(hash, 0, { ...encrypted, ciphertext: bytes.toString("base64url") }));
  const nonce = randomBytes(12);
  const other = createCipheriv("aes-256-gcm", key, nonce);
  other.setAAD(Buffer.from(JSON.stringify(["storefront-auth-v1", hash, 0, "v1"])));
  const ciphertext = Buffer.concat([other.update(JSON.stringify(tokens), "utf8"), other.final()]);
  const otherApp = { keyId: "v1", ciphertext: Buffer.concat([nonce, other.getAuthTag(), ciphertext]).toString("base64url") };
  assert.throws(() => vault.decrypt(hash, 0, otherApp));
});

test("鍵ローテーション中は旧鍵の復号と新鍵の暗号化を分離する", () => {
  const encrypted = vault.encrypt(hash, 0, tokens);
  const rotated = new StaffTokenVault("v2", new Map([["v1", key], ["v2", randomBytes(32)]]));
  assert.deepEqual(rotated.decrypt(hash, 0, encrypted), tokens);
  assert.equal(rotated.encrypt(hash, 0, tokens).keyId, "v2");
  assert.throws(() => rotated.encrypt(hash, 0, { accessToken: "", refreshToken: tokens.refreshToken }));
  assert.throws(() => referenceHash("invalid-reference"));
});
