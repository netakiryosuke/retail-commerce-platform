import { spawnSync } from "node:child_process";
import test from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { SessionStore, type SessionDatabase, type SessionQuery } from "../src/lib/auth/session/session-store.ts";
import { TokenVault, newSessionReference, referenceHash } from "../src/lib/auth/session/token-vault.ts";

const tokens = { accessToken: "example-access", refreshToken: "example-refresh", idToken: "example-id" };
const key = randomBytes(32);
const vault = new TokenVault("v1", new Map([["v1", key]]));
const reference = newSessionReference();
const hash = referenceHash(reference);

test("トークン暗号文は参照・世代・鍵版と結合し改変を拒否する", () => {
  const encrypted = vault.encrypt(hash, 0, tokens);
  assert.deepEqual(vault.decrypt(hash, 0, encrypted), tokens);
  assert.notEqual(vault.encrypt(hash, 0, tokens).ciphertext, encrypted.ciphertext);
  assert.throws(() => vault.decrypt(hash, 1, encrypted));
  assert.throws(() => vault.decrypt(referenceHash(newSessionReference()), 0, encrypted));
  assert.throws(() => vault.decrypt(hash, 0, { ...encrypted, keyId: "unknown" }));
  const bytes = Buffer.from(encrypted.ciphertext, "base64url");
  bytes[bytes.length - 1] ^= 1;
  assert.throws(() => vault.decrypt(hash, 0, { ...encrypted, ciphertext: bytes.toString("base64url") }));
  const rotated = new TokenVault("v2", new Map([["v1", key], ["v2", randomBytes(32)]]));
  assert.deepEqual(rotated.decrypt(hash, 0, encrypted), tokens);
  assert.equal(rotated.encrypt(hash, 0, tokens).keyId, "v2");
});

test("DBに保存するのは参照ハッシュと暗号文だけ", async () => {
  let values: readonly unknown[] = [];
  const database: SessionDatabase = {
    async transaction<T>(work: (connection: SessionQuery) => Promise<T>) { return work(database); },
    async query<Row>(_sql: string, parameters: readonly unknown[]): Promise<readonly Row[]> {
      values = parameters;
      return _sql.includes("INSERT INTO auth_sessions") ? [{ inserted: true }] as Row[] : [];
    },
  };
  const created = await new SessionStore(database, vault).create(
    { issuer: "issuer", subject: "subject", sid: "sid", authenticatedAt: 1, issuedAt: 1 }, tokens, new Date(), new Date(), 60);
  assert.equal(values[0], referenceHash(created));
  for (const secret of [created, ...Object.values(tokens)]) {
    assert.ok(!JSON.stringify(values).includes(secret));
  }
  assert.deepEqual(vault.decrypt(referenceHash(created), 0,
    { keyId: String(values[4]), ciphertext: String(values[5]) }), tokens);
});

test("更新権のない結果やDBエラーで処理を成功扱いしない", async () => {
  const encrypted = vault.encrypt(hash, 0, tokens);
  const statements: string[] = [];
  const database: SessionDatabase = {
    async transaction<T>(work: (connection: SessionQuery) => Promise<T>) { return work(database); },
    async query<Row>(sql: string): Promise<readonly Row[]> {
      statements.push(sql);
      if (sql.includes("SET refresh_claim")) {
        return [{ generation: 0, key_id: encrypted.keyId, encrypted_tokens: encrypted.ciphertext, issuer: "issuer", subject: "subject", identity_session: "sid" }] as Row[];
      }
      return [];
    },
  };
  const store = new SessionStore(database, vault);
  assert.equal(await store.readAccess(reference, 60), null);
  const claim = await store.acquireRefresh(reference, 10, 15);
  assert.ok(claim);
  assert.deepEqual(claim.tokens, tokens);
  await store.revoke(reference);
  assert.equal(await store.completeRefresh(claim, tokens, new Date()), false);
  assert.match(statements[1], /refresh_claim IS NULL/);
  assert.match(statements[3], /generation = \$2 AND refresh_claim = \$3/);
  assert.match(statements[3], /revoked_at IS NULL AND refresh_deadline > clock_timestamp/);
  const failed = new SessionStore({ async query() { throw Error("DB unavailable"); },
    async transaction() { throw Error("DB unavailable"); } }, vault);
  await assert.rejects(failed.acquireRefresh(reference, 10, 15));
  await assert.rejects(failed.readAccess(reference, 60));
  await assert.rejects(failed.revoke(reference));
});

test("サーバー条件なしでは認証ストアと DB 接続を読み込めない", () => {
  for (const module of ["session/session-store.ts", "postgres-session-database.ts"]) {
    const result = spawnSync(process.execPath, [`src/lib/auth/${module}`], { encoding: "utf8" });
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /cannot be imported from a Client Component/);
  }
});
