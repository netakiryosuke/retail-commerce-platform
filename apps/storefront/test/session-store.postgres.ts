import test from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { PostgresSessionDatabase } from "../src/infrastructure/auth/postgres-session-database.ts";
import { SessionAccess } from "../src/infrastructure/auth/session-access.ts";
import { SessionStore } from "../src/infrastructure/auth/session-store.ts";
import { TokenVault, referenceHash } from "../src/infrastructure/auth/token-vault.ts";

const connectionString = process.env.STOREFRONT_AUTH_TEST_DATABASE_URL;
if (!connectionString) throw new Error("STOREFRONT_AUTH_TEST_DATABASE_URL is required");

const left = new PostgresSessionDatabase({ connectionString, max: 4 });
const right = new PostgresSessionDatabase({ connectionString, max: 4 });
const key = randomBytes(32);
const store = new SessionStore(left, new TokenVault("v1", new Map([["v1", key]])));
const peer = new SessionStore(right, new TokenVault("v1", new Map([["v1", key]])));
const identity = { issuer: "test-issuer", subject: "test-subject", sid: "test-sid", issuedAt: Math.floor(Date.now() / 1000) };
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

test("sid指定で同じ主体の別セッションを保護し、進行中のrefresh保存を拒否する", async () => {
  const id = randomBytes(8).toString("hex");
  const firstIdentity = { ...identity, subject: id, sid: id + "-1" };
  const secondIdentity = { ...firstIdentity, sid: id + "-2" };
  const expiry = new Date(Date.now() + 10_000);
  const absolute = new Date(Date.now() + 120_000);
  const first = await store.create(firstIdentity, tokens, expiry, absolute, 60);
  const second = await peer.create(secondIdentity, tokens, expiry, absolute, 60);
  const claim = await store.acquireRefresh(first, 20, 30);
  assert.ok(claim);
  const event = { issuer: identity.issuer, sid: firstIdentity.sid, subject: id,
    issuedAt: identity.issuedAt, expiresAt: identity.issuedAt + 120, jti: id };
  await Promise.all(Array.from({ length: 8 }, (_, index) =>
    (index % 2 ? store : peer).revokeIdentity(event)));
  assert.equal(await store.completeRefresh(claim, nextTokens, expiry), false);
  assert.equal(await peer.readAccess(first, 60), null);
  assert.equal(await peer.readAccess(second, 60), tokens.accessToken);
  await assert.rejects(store.create(firstIdentity, tokens, expiry, absolute, 60));
  await assert.rejects(peer.revokeIdentity({ ...event, subject: "different" }));
  const [record] = await left.query<{ count: string }>(
    "SELECT count(*) FROM auth_logout_events WHERE issuer = $1 AND subject = $2", [identity.issuer, id]);
  assert.equal(record.count, "1");
});

test("subのみでは主体全体を失効させ、遅れて到着した古いログインを拒否する", async () => {
  const subject = randomBytes(8).toString("hex");
  const expiry = new Date(Date.now() + 10_000);
  const absolute = new Date(Date.now() + 120_000);
  const first = await store.create({ ...identity, subject, sid: subject + "-1" }, tokens, expiry, absolute, 60);
  const second = await peer.create({ ...identity, subject, sid: subject + "-2" }, tokens, expiry, absolute, 60);
  await peer.revokeIdentity({ issuer: identity.issuer, subject, jti: subject,
    issuedAt: identity.issuedAt + 1, expiresAt: identity.issuedAt + 121 });
  assert.equal(await store.readAccess(first, 60), null);
  assert.equal(await peer.readAccess(second, 60), null);
  await assert.rejects(store.create({ ...identity, subject, sid: subject + "-3" }, tokens, expiry, absolute, 60));
  const newReference = await store.create({ ...identity, subject, sid: subject + "-4",
    issuedAt: identity.issuedAt + 2 }, tokens, expiry, absolute, 60);
  assert.equal(await peer.readAccess(newReference, 60), tokens.accessToken);
});

test("失効とログイン作成の同時実行でも旧セッションは残らない", async () => {
  const subject = randomBytes(8).toString("hex");
  const login = { ...identity, subject, sid: subject + "-sid" };
  const expiry = new Date(Date.now() + 10_000);
  const absolute = new Date(Date.now() + 120_000);
  const [created, revoked] = await Promise.allSettled([
    store.create(login, tokens, expiry, absolute, 60),
    peer.revokeIdentity({ issuer: identity.issuer, subject, sid: login.sid, jti: subject,
      issuedAt: identity.issuedAt, expiresAt: identity.issuedAt + 120 }),
  ]);
  assert.equal(revoked.status, "fulfilled");
  if (created.status === "fulfilled") assert.equal(await peer.readAccess(created.value, 60), null);
  await assert.rejects(peer.create(login, tokens, expiry, absolute, 60));
});

test("異なるBFF接続の16要求は一回refreshし全員が保存済み新世代を読む", async () => {
  const reference = await create();
  let calls = 0;
  const provider = { async refresh() {
    calls++;
    await new Promise(resolve => setTimeout(resolve, 120));
    return { tokens: nextTokens, accessExpiry: new Date(Date.now() + 120_000) };
  } };
  const a = new SessionAccess(store, provider);
  const b = new SessionAccess(peer, provider);
  const results = await Promise.all(Array.from({ length: 16 }, (_, i) => (i % 2 ? a : b).get(reference)));
  assert.equal(calls, 1);
  assert.deepEqual(results, Array(16).fill(nextTokens.accessToken));
});

test("refreshの応答喪失は全並列要求を再認証にし旧tokenを再送しない", async () => {
  const reference = await create();
  let calls = 0;
  const provider = { async refresh(): Promise<never> {
    calls++;
    await new Promise(resolve => setTimeout(resolve, 120));
    throw new Error("response lost");
  } };
  const a = new SessionAccess(store, provider);
  const b = new SessionAccess(peer, provider);
  const results = await Promise.all(Array.from({ length: 16 }, (_, i) => (i % 2 ? a : b).get(reference)));
  assert.equal(calls, 1);
  assert.deepEqual(results, Array(16).fill(null));
  assert.equal(await b.get(reference), null);
  assert.equal(calls, 1);
});

test("refresh送信後の通常logoutは遅れて届いた成功応答の保存を拒否する", async () => {
  const reference = await create();
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  let started!: () => void;
  const signal = new Promise<void>(resolve => { started = resolve; });
  const a = new SessionAccess(store, { async refresh() {
    started();
    await pending;
    return { tokens: nextTokens, accessExpiry: new Date(Date.now() + 120_000) };
  } });
  const result = a.get(reference);
  await signal;
  await peer.revoke(reference);
  release();
  assert.equal(await result, null);
  assert.equal(await peer.readAccess(reference, 60), null);
});

test("期限切れの更新担当は新しいprovider要求を発生させない", async () => {
  const reference = await create();
  assert.ok(await store.acquireRefresh(reference, 30, 1));
  await right.query("SELECT pg_sleep(1.1)", []);
  const access = new SessionAccess(peer, { async refresh(): Promise<never> {
    throw new Error("Must not call provider");
  } });
  assert.equal(await access.get(reference), null);
});
