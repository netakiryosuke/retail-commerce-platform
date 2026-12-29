import test from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { PostgresSessionDatabase } from "../src/infrastructure/auth/postgres-session-database.ts";
import { SessionStore } from "../src/infrastructure/auth/session-store.ts";
import { TokenVault, referenceHash } from "../src/infrastructure/auth/token-vault.ts";

const connectionString = process.env.STOREFRONT_AUTH_TEST_DATABASE_URL;
if (!connectionString) throw new Error("STOREFRONT_AUTH_TEST_DATABASE_URL is required");

const left = new PostgresSessionDatabase({ connectionString, max: 4 });
const right = new PostgresSessionDatabase({ connectionString, max: 4 });
const key = randomBytes(32);
const store = new SessionStore(left, new TokenVault("v1", new Map([["v1", key]])));
const peer = new SessionStore(right, new TokenVault("v1", new Map([["v1", key]])));
const identity = { issuer: "test-issuer", subject: "test-subject", sid: "test-sid" };
const tokens = { accessToken: "test-access", refreshToken: "test-refresh", idToken: "test-id" };
const nextTokens = { accessToken: "next-access", refreshToken: "next-refresh" };

test.after(async () => {
  await Promise.all([left.close(), right.close()]);
});

const create = (accessSeconds = 10, idleSeconds = 60) => store.create(identity, tokens,
  new Date(Date.now() + accessSeconds * 1000), new Date(Date.now() + 120_000), idleSeconds);

test("専用接続ユーザーはスーパーユーザーでもテーブル所有者でもない", async () => {
  const [row] = await left.query<{ db: string; role: string; rolsuper: boolean; owner: boolean }>(
    `SELECT current_database() AS db, current_user::text AS role, r.rolsuper,
      pg_has_role(c.relowner, 'USAGE') AS owner
      FROM pg_roles r CROSS JOIN pg_class c
      WHERE r.rolname = current_user AND c.oid = 'public.auth_sessions'::regclass`, []);
  assert.deepEqual(row, { db: "storefront_auth", role: "storefront_auth_app", rolsuper: false, owner: false });
  await assert.rejects(left.query("CREATE TABLE forbidden_test (id int)", []));
  await assert.rejects(left.query("DELETE FROM auth_sessions WHERE false", []));
});

test("異なる接続プールの16並列要求のうち1件だけが更新できる", async () => {
  const reference = await create();
  assert.equal(await peer.readAccess(reference, 60), tokens.accessToken);
  const requests = Array.from({ length: 16 }, (_, i) =>
    (i % 2 === 0 ? store : peer).acquireRefresh(reference, 20, 30));
  const claims = (await Promise.all(requests)).filter(claim => claim !== null);
  assert.equal(claims.length, 1);
  const claim = claims[0];
  assert.equal(await peer.readAccess(reference, 60), null);
  assert.equal(await store.completeRefresh(claim, nextTokens, new Date(Date.now() + 60_000)), true);
  assert.equal(await peer.completeRefresh(claim, nextTokens, new Date(Date.now() + 60_000)), false);
  assert.equal(await peer.readAccess(reference, 60), nextTokens.accessToken);
  const [raw] = await left.query<{ reference_hash: string; encrypted_tokens: string }>(
    "SELECT reference_hash, encrypted_tokens FROM auth_sessions WHERE reference_hash = $1", [referenceHash(reference)]);
  assert.notEqual(raw.reference_hash, reference);
  for (const secret of Object.values(nextTokens)) assert.ok(!raw.encrypted_tokens.includes(secret));
});

test("別接続の失効は進行中の更新より優先され、新しいプールからも読めない", async () => {
  const reference = await create();
  const claim = await store.acquireRefresh(reference, 20, 30);
  assert.ok(claim);
  await peer.revoke(reference);
  assert.equal(await store.completeRefresh(claim, nextTokens, new Date(Date.now() + 60_000)), false);
  const restarted = new PostgresSessionDatabase({ connectionString });
  try {
    const newStore = new SessionStore(restarted, new TokenVault("v1", new Map([["v1", key]])));
    assert.equal(await newStore.readAccess(reference, 60), null);
    assert.equal(await newStore.acquireRefresh(reference, 20, 30), null);
  } finally {
    await restarted.close();
  }
});

test("失われた更新権は期限経過後も再取得せず再認証が必要となる", async () => {
  const reference = await create();
  const claim = await store.acquireRefresh(reference, 20, 1);
  assert.ok(claim);
  await right.query("SELECT pg_sleep(1.1)", []);
  assert.equal(await peer.acquireRefresh(reference, 20, 30), null);
  assert.equal(await peer.completeRefresh(claim, nextTokens, new Date(Date.now() + 60_000)), false);
  assert.equal(await peer.readAccess(reference, 60), null);
});

test("無操作期限を過ぎたセッションは再開できない", async () => {
  const reference = await create(10, 1);
  await right.query("SELECT pg_sleep(1.1)", []);
  assert.equal(await peer.readAccess(reference, 60), null);
  assert.equal(await peer.acquireRefresh(reference, 20, 30), null);
});
