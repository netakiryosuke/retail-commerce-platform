import { createServer } from "node:http";
import { once } from "node:events";
import { exportJWK, generateKeyPair, SignJWT, type JWTPayload } from "jose";
import { POST } from "../src/app/api/auth/backchannel-logout/route.ts";
import { LOGOUT_EVENT } from "../src/lib/auth/keycloak/keycloak-tokens.ts";
import test from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { Client } from "pg";
import { PostgresSessionDatabase } from "../src/lib/auth/postgres-session-database.ts";
import { SessionAccess } from "../src/lib/auth/session/session-access.ts";
import { SessionStore } from "../src/lib/auth/session/session-store.ts";
import { TokenVault, referenceHash } from "../src/lib/auth/session/token-vault.ts";

const connectionString = process.env.STOREFRONT_AUTH_TEST_DATABASE_URL;
if (!connectionString) throw new Error("STOREFRONT_AUTH_TEST_DATABASE_URL is required");
const adminConnectionString = process.env.STOREFRONT_AUTH_TEST_ADMIN_DATABASE_URL;
if (!adminConnectionString) throw new Error("STOREFRONT_AUTH_TEST_ADMIN_DATABASE_URL is required");

const left = new PostgresSessionDatabase({ connectionString, max: 4, application_name: "storefront-test-left" });
const right = new PostgresSessionDatabase({ connectionString, max: 4 });
const key = randomBytes(32);
const store = new SessionStore(left, new TokenVault("v1", new Map([["v1", key]])));
const peer = new SessionStore(right, new TokenVault("v1", new Map([["v1", key]])));
const now = () => Math.floor(Date.now() / 1000);
const identity = { authenticatedAt: now(), issuer: "test-issuer", subject: "test-subject", sid: "test-sid", issuedAt: Math.floor(Date.now() / 1000) };
const tokens = { accessToken: "test-access", refreshToken: "test-refresh", idToken: "test-id" };
const nextTokens = { accessToken: "next-access", refreshToken: "next-refresh" };

test.before(async () => { await nextLogin(); });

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
  // 権限エラーで接続プールごとに受付が停止するため、検査ごとにプールを分ける。
  for (const statement of ["CREATE TABLE forbidden_test (id int)", "DELETE FROM auth_sessions WHERE false",
    "UPDATE auth_session_gate SET accepting = FALSE WHERE false"]) {
    const probe = new PostgresSessionDatabase({ connectionString });
    try { await assert.rejects(probe.query(statement, [])); } finally { await probe.close(); }
  }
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
    authenticatedAt: identity.issuedAt + 2, issuedAt: identity.issuedAt + 2 }, tokens, expiry, absolute, 60);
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

async function maintenance<T>(work: (admin: Client) => Promise<T>): Promise<T> {
  const admin = new Client({ connectionString: adminConnectionString });
  await admin.connect();
  try { return await work(admin); } finally { await admin.end(); }
}

const closeSql = readFileSync(new URL("../db/operations/close.sql", import.meta.url), "utf8");
const recoverSql = readFileSync(new URL("../db/operations/recover.sql", import.meta.url), "utf8");

async function nextLogin() {
  const [gate] = await left.query<{ boundary: string }>(
    "SELECT authenticated_after::text AS boundary FROM auth_session_gate WHERE singleton", []);
  const boundary = Number(gate.boundary);
  await new Promise(resolve => setTimeout(resolve, Math.max(0, (boundary + 1) * 1000 - Date.now() + 20)));
  identity.authenticatedAt = identity.issuedAt = now();
  return boundary;
}

test("失効を記録できない障害の復旧で旧参照・遅延ログイン・進行中refreshを拒否し再認証だけ許す", async () => {
  const reference = await create();
  const pending = await create();
  const claim = await store.acquireRefresh(pending, 30, 15);
  assert.ok(claim);
  await maintenance(async admin => {
    await assert.rejects(admin.query(recoverSql));
    await admin.query("ROLLBACK");
    await admin.query(closeSql);
    assert.equal((await admin.query("SELECT accepting FROM auth_session_gate")).rows[0].accepting, false);
  });
  await assert.rejects(store.readAccess(reference, 60));
  await assert.rejects(peer.readAccess(reference, 60));
  await assert.rejects(peer.revoke(reference));
  await assert.rejects(peer.revokeIdentity({ issuer: identity.issuer, subject: identity.subject,
    sid: identity.sid, jti: "unrecorded-logout", issuedAt: identity.issuedAt, expiresAt: identity.issuedAt + 120 }));
  const restarted = new PostgresSessionDatabase({ connectionString });
  try {
    const fresh = new SessionStore(restarted, new TokenVault("v1", new Map([["v1", key]])));
    await assert.rejects(fresh.readAccess(reference, 60));
    await maintenance(async admin => {
      await admin.query(recoverSql.replace(/COMMIT;\s*$/, ""));
      const delayedLogin = assert.rejects(create(), /Fresh authentication required/);
      for (let attempt = 0; attempt < 50; attempt++) {
        const waiting = await admin.query(
          "SELECT 1 FROM pg_locks WHERE locktype = 'advisory' AND classid = 48130 AND objid = 1 AND NOT granted");
        if (waiting.rowCount) break;
        if (attempt === 49) assert.fail("ログイン要求が復旧ロック待ちにならなかった");
        await new Promise(resolve => setTimeout(resolve, 20));
      }
      await admin.query("COMMIT");
      await delayedLogin;
    });
    assert.equal(await fresh.readAccess(reference, 60), null);
    assert.equal(await store.readAccess(reference, 60), null);
    assert.equal(await peer.completeRefresh(claim, nextTokens, new Date(Date.now() + 60_000)), false);
    const delayed = { ...identity };
    const boundary = await nextLogin();
    const replay = (login: typeof identity) => fresh.create(login, tokens,
      new Date(Date.now() + 60_000), new Date(Date.now() + 120_000), 60);
    await assert.rejects(replay(delayed), /Fresh authentication required/);
    await assert.rejects(replay({ ...delayed, issuedAt: now() }), /Fresh authentication required/);
    await assert.rejects(replay({ ...identity, authenticatedAt: boundary }), /Fresh authentication required/);
    await assert.rejects(replay({ ...identity, authenticatedAt: NaN }), /Invalid authentication time/);
    await assert.rejects(replay({ ...identity, issuedAt: now() + 60 }), /Fresh authentication required/);
    const newReference = await create();
    assert.equal(await peer.readAccess(newReference, 60), tokens.accessToken);
  } finally { await restarted.close(); }
});

test("DB起動時刻が異なればBFF再起動後も受付を拒否し、復旧後は旧世代を復活させない", async () => {
  const old = await create();
  await maintenance(async admin => {
    // CI の共有 DB を停止せずに再起動を模擬する。
    await admin.query("UPDATE auth_session_gate SET server_started_at = server_started_at - interval '1 second'");
  });
  const restarted = new PostgresSessionDatabase({ connectionString });
  try {
    const fresh = new SessionStore(restarted, new TokenVault("v1", new Map([["v1", key]])));
    await assert.rejects(fresh.readAccess(old, 60));
    await assert.rejects(peer.readAccess(old, 60));
    await maintenance(async admin => { await admin.query(closeSql); await admin.query(recoverSql); });
    await nextLogin();
    assert.equal(await fresh.readAccess(old, 60), null);
    assert.equal(await peer.readAccess(old, 60), null);
  } finally { await restarted.close(); }
});

test("接続切断を観測したBFFは独自に再受付せず、管理復旧後だけ新世代を読める", async () => {
  const old = await create();
  const failed = assert.rejects(left.query("SELECT pg_sleep(4)", []));
  await maintenance(async admin => {
    let pid: number | undefined;
    for (let attempt = 0; attempt < 30; attempt++) {
      const result = await admin.query(
        "SELECT pid FROM pg_stat_activity WHERE application_name = $1 AND query = $2 AND state = 'active'",
        ["storefront-test-left", "SELECT pg_sleep(4)"]);
      if (result.rowCount) { pid = result.rows[0].pid; break; }
      await new Promise(resolve => setTimeout(resolve, 50));
    }
    assert.ok(pid);
    await admin.query("SELECT pg_terminate_backend($1)", [pid]);
  });
  await failed;
  await assert.rejects(store.readAccess(old, 60));
  await maintenance(async admin => { await admin.query(closeSql); });
  await assert.rejects(peer.readAccess(old, 60));
  await maintenance(async admin => { await admin.query(recoverSql); });
  assert.equal(await store.readAccess(old, 60), null);
  assert.equal(await peer.readAccess(old, 60), null);
  await nextLogin();
  const current = await create();
  assert.equal(await peer.readAccess(current, 60), tokens.accessToken);
});

test("失効通知のPOSTは署名と主体を検証し、永続化した失効を再送や遅延更新で巻き戻さない", async context => {
  const keys = await generateKeyPair("RS256");
  const publicKey = await exportJWK(keys.publicKey);
  let available = false;
  const server = createServer((request, response) => {
    if (!available || request.url !== "/realms/customer/protocol/openid-connect/certs") {
      response.writeHead(503).end();
      return;
    }
    response.end(JSON.stringify({ keys: [{ ...publicKey, kid: "current" }] }));
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  context.after(() => { server.close(); });
  const address = server.address();
  assert.ok(address && typeof address !== "string");
  const issuer = `http://127.0.0.1:${address.port}/realms/customer`;
  assert.ok(connectionString);
  process.env.STOREFRONT_AUTH_DATABASE_URL = connectionString;
  process.env.STOREFRONT_AUTH_TOKEN_KEY = key.toString("base64url");
  process.env.STOREFRONT_KEYCLOAK_ISSUER = issuer;

  await nextLogin();
  const subject = randomBytes(16).toString("hex");
  const expiry = new Date(Date.now() + 60_000);
  const login = (sid: string) => store.create({ ...identity, issuer, subject, sid }, tokens,
    expiry, new Date(Date.now() + 120_000), 60);
  const first = await login("one");
  const second = await login("two");
  const third = await login("three");
  const event = { iss: issuer, aud: "storefront", jti: subject, iat: now(), exp: now() + 120,
    events: { [LOGOUT_EVENT]: {} }, sid: "one", sub: subject };
  async function send(fields: JWTPayload, status: number, signingKey = keys.privateKey) {
    const token = await new SignJWT(fields).setProtectedHeader({ alg: "RS256", kid: "current" }).sign(signingKey);
    const response = await POST(new Request("https://example.test/api/auth/backchannel-logout", {
      method: "POST", body: new URLSearchParams({ logout_token: token }),
    }));
    assert.equal(response.status, status);
    assert.equal(response.headers.get("cache-control"), "no-store");
    assert.equal(await response.text(), "");
  }

  await send(event, 503);
  available = true;
  await send(event, 400, (await generateKeyPair("RS256")).privateKey);
  for (const invalid of [{ sub: "other" }, { sid: undefined, sub: undefined },
    { iss: "other" }, { aud: "other" }, { iat: now() + 60 }]) {
    await send({ ...event, ...invalid }, 400);
  }
  assert.equal(await peer.readAccess(first, 60), tokens.accessToken);
  assert.equal((await peerDatabaseEvents()).length, 0);

  const claim = await store.acquireRefresh(first, 120, 30);
  assert.ok(claim);
  await send(event, 200);
  await send(event, 200);
  await send({ ...event, sid: "two" }, 400);
  assert.equal((await peerDatabaseEvents()).length, 1);
  assert.equal(await store.completeRefresh(claim, nextTokens, expiry), false);
  assert.equal(await peer.readAccess(first, 60), null);
  assert.equal(await peer.readAccess(second, 60), tokens.accessToken);
  await send({ ...event, jti: subject + "-2", sid: "two", sub: undefined }, 200);
  assert.equal(await peer.readAccess(second, 60), null);
  assert.equal(await peer.readAccess(third, 60), tokens.accessToken);
  await send({ ...event, jti: subject + "-3", sid: undefined }, 200);
  assert.equal(await peer.readAccess(third, 60), null);

  function peerDatabaseEvents() {
    return right.query("SELECT 1 FROM auth_logout_events WHERE issuer = $1 AND (subject = $2 OR identity_session = $3)", [issuer, subject, event.sid]);
  }
});
