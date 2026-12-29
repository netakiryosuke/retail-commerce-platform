import console from "node:console";
import process from "node:process";
import { Buffer } from "node:buffer";
import assert from "node:assert/strict";
import { decode } from "next-auth/jwt";
import pg from "pg";
import { referenceHash, TokenVault } from "../../src/infrastructure/auth/token-vault.ts";

let serialized = "";
for await (const chunk of process.stdin) serialized += chunk;
const { sessionCookie, artifacts, generation } = JSON.parse(serialized);
const cookie = await decode({
  token: sessionCookie.value,
  salt: sessionCookie.name,
  secret: process.env.AUTH_SECRET,
});
assert.ok(cookie && typeof cookie.reference === "string");
assert.deepEqual(Object.keys(cookie).sort(), ["exp", "iat", "jti", "reference"]);
const hash = referenceHash(cookie.reference);
const db = new pg.Client({ connectionString: process.env.STOREFRONT_AUTH_DATABASE_URL });
await db.connect();
try {
  const result = await db.query(
    "SELECT reference_hash, generation, key_id, encrypted_tokens FROM auth_sessions WHERE reference_hash = $1", [hash]);
  assert.equal(result.rowCount, 1);
  const row = result.rows[0];
  assert.equal(row.generation, generation);
  const vault = new TokenVault("v1", new Map([["v1", Buffer.from(process.env.STOREFRONT_AUTH_TOKEN_KEY, "base64url")]]));
  const tokens = vault.decrypt(hash, row.generation, { keyId: row.key_id, ciphertext: row.encrypted_tokens });
  for (const token of Object.values(tokens)) {
    // Do not put raw values in assertion errors or command output.
    if (row.encrypted_tokens.includes(token) || artifacts.some(artifact => artifact.includes(token))) {
      throw new Error("Unexpected raw token exposure");
    }
  }
  if (artifacts.some(artifact => artifact.includes(cookie.reference))) {
    throw new Error("Unexpected raw session reference exposure");
  }
  if (generation === 0) {
    // Only the disposable browser-test session enters the refresh window.
    await db.query("UPDATE auth_sessions SET access_expires_at = now() + interval '10 seconds' WHERE reference_hash = $1", [hash]);
  }
  console.log("JWE参照のみ、DB暗号文、ブラウザのCookie・HTML・session応答・Client bundleに生トークンなし");
} finally {
  await db.end();
}
