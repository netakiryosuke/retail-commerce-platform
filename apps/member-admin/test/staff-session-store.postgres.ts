import test from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { Client, type ClientConfig } from "pg";
import { StaffPostgresSessionDatabase, type StaffDatabaseFixtureProof } from "../src/lib/auth/postgres-session-database.ts";
import { StaffSessionStore } from "../src/lib/auth/session/session-store.ts";
import { StaffTokenVault, referenceHash } from "../src/lib/auth/session/token-vault.ts";
import type { VerifiedStaffIdentity } from "../src/lib/auth/keycloak/staff-tokens.ts";

const marker = process.env.MEMBER_ADMIN_AUTH_TEST_MARKER;
const systemId = process.env.MEMBER_ADMIN_AUTH_TEST_SYSTEM_ID;
const dataDirectory = process.env.MEMBER_ADMIN_AUTH_TEST_DATA_DIRECTORY;
const port = Number(process.env.MEMBER_ADMIN_AUTH_TEST_PORT);
const startedAt = Number(process.env.MEMBER_ADMIN_AUTH_TEST_STARTED_AT);
const appUrl = process.env.MEMBER_ADMIN_AUTH_TEST_DATABASE_URL;
const adminUrl = process.env.MEMBER_ADMIN_AUTH_TEST_ADMIN_DATABASE_URL;
if (process.env.MEMBER_ADMIN_AUTH_TEST_ISOLATED !== "true" || !marker || !/^[0-9a-f]{64}$/.test(marker) ||
    !systemId || !/^[0-9]+$/.test(systemId) || !dataDirectory?.startsWith("/") ||
    !Number.isSafeInteger(port) || port < 1 || port > 65535 ||
    !Number.isSafeInteger(startedAt) || startedAt <= 0 || !appUrl || !adminUrl) throw new Error("Isolated staff database fixture configuration required");

function fixtureConnection(raw: string, user: string): ClientConfig {
  try {
    const url = new URL(raw);
    if (!["postgres:", "postgresql:"].includes(url.protocol) || url.hostname !== "127.0.0.1" ||
        url.username !== user || url.pathname !== "/member_admin_auth" || !url.port || !url.password ||
        url.search || url.hash) throw new Error("Invalid fixture connection");
    return { host: "127.0.0.1", port: Number(url.port), database: "member_admin_auth", user,
      password: decodeURIComponent(url.password), ssl: false, options: "-c search_path=public,pg_catalog" };
  } catch { throw new Error("Isolated staff database fixture URL rejected"); }
}

const appConfig = fixtureConnection(appUrl, "member_admin_auth_app");
const adminConfig = fixtureConnection(adminUrl, "member_admin_auth_owner");
if (appConfig.port !== port || adminConfig.port !== port) throw new Error("Isolated staff database fixture ports differ");
const fixture: StaffDatabaseFixtureProof = Object.freeze({ systemId, dataDirectory, port, startedAt, marker });
const left = new StaffPostgresSessionDatabase(appUrl, fixture);
const right = new StaffPostgresSessionDatabase(appUrl, fixture);
const vault = new StaffTokenVault("v1", new Map([["v1", randomBytes(32)]]));
const issuer = "https://identity.example.test/realms/staff";
const store = new StaffSessionStore(left, vault, issuer);
const peer = new StaffSessionStore(right, vault, issuer);
const tokens = { accessToken: "synthetic-access", refreshToken: "synthetic-refresh", idToken: "synthetic-id" };
const nextTokens = { accessToken: "synthetic-next-access", refreshToken: "synthetic-next-refresh" };

async function maintenance<T>(work: (admin: Client) => Promise<T>): Promise<T> {
  const admin = new Client(adminConfig);
  try {
    await admin.connect();
    await admin.query("BEGIN");
    const result = await admin.query(`SELECT current_database() = 'member_admin_auth'
      AND current_user = 'member_admin_auth_owner' AND session_user = current_user
      AND (SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database()) = current_user
      AND (SELECT count(*) = 4 AND bool_and(pg_get_userbyid(c.relowner) = current_user)
        FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public' AND c.relname IN ('auth_sessions', 'auth_logout_events', 'auth_session_gate', 'staff_test_fixture_guard'))
      AND public.staff_test_fixture_matches($1,$2,$3,$4,$5) AS allowed`,
    [fixture.systemId, fixture.dataDirectory, fixture.port, fixture.startedAt, fixture.marker]);
    if (result.rows[0]?.allowed !== true) throw new Error("Fixture identity mismatch");
    const value = await work(admin);
    await admin.query("COMMIT");
    return value;
  } catch {
    await admin.query("ROLLBACK").catch(() => {});
    throw new Error("Isolated staff database maintenance failed");
  } finally { await admin.end().catch(() => {}); }
}

test.before(async () => {
  await left.query("SELECT 1", []);
  await right.query("SELECT 1", []);
  await maintenance(async () => {});
});

test.after(async () => { await Promise.all([left.close(), right.close()]); });

function identity(): VerifiedStaffIdentity {
  const subject = randomBytes(16).toString("hex");
  const now = Math.floor(Date.now() / 1000);
  return { issuer, subject, sid: subject + "-sid", authenticatedAt: now, issuedAt: now,
    roles: ["search"], accessExpiry: new Date(Date.now() + 10_000) };
}

const create = (login = identity()) => store.create(login, tokens, new Date(Date.now() + 120_000), 60);
function operationSql(name: "close" | "recover"): string {
  const sql = readFileSync(new URL("../db/operations/" + name + ".sql", import.meta.url), "utf8");
  if (!/^BEGIN;$/m.test(sql) || !/COMMIT;\s*$/.test(sql)) throw new Error("Invalid fixture operation");
  return sql.replace(/^BEGIN;$/m, "").replace(/COMMIT;\s*$/, "");
}
const closeSql = operationSql("close");
const recoverSql = operationSql("recover");

test("マーカー不一致の同じ借用接続では書込みコールバックが実行されない", async () => {
  const reference = await create();
  const wrongMarker = (marker[0] === "a" ? "b" : "a") + marker.slice(1);
  const wrong = new StaffPostgresSessionDatabase(appUrl, { ...fixture, marker: wrongMarker });
  let invoked = false;
  try {
    await assert.rejects(wrong.transaction(async connection => {
      invoked = true;
      await connection.query("UPDATE auth_sessions SET revoked_at = clock_timestamp() WHERE reference_hash = $1", [referenceHash(reference)]);
    }));
    assert.equal(invoked, false);
    assert.equal(await peer.readAccess(reference, 60), tokens.accessToken);
  } finally { await wrong.close(); }
});

test("専用非所有アプリロールで並列更新は一件だけ許しBCLは旧世代の保存を拒否する", async () => {
  const login = identity();
  const reference = await create(login);
  assert.equal(await peer.readAccess(reference, 60), tokens.accessToken);
  const claims = (await Promise.all(Array.from({ length: 16 }, (_, i) =>
    (i % 2 ? store : peer).acquireRefresh(reference, 20, 30)))).filter(claim => claim !== null);
  assert.equal(claims.length, 1);
  const [claim] = claims;
  const event = { issuer, subject: login.subject, sid: login.sid, jti: randomBytes(16).toString("hex"),
    issuedAt: login.issuedAt, expiresAt: login.issuedAt + 120 };
  await Promise.all(Array.from({ length: 8 }, (_, i) => (i % 2 ? store : peer).revokeIdentity(event)));
  assert.equal(await store.completeRefresh(claim, nextTokens, new Date(Date.now() + 60_000)), false);
  assert.equal(await peer.readAccess(reference, 60), null);
  await assert.rejects(store.create(login, tokens, new Date(Date.now() + 120_000), 60));
  await assert.rejects(peer.revokeIdentity({ ...event, subject: "different" }));
  const [count] = await left.query<{ count: string }>(
    "SELECT count(*) FROM auth_logout_events WHERE issuer = $1 AND subject = $2", [issuer, login.subject]);
  assert.equal(count.count, "1");
});

test("異常を観測したプロセスと停止中のゲートは受付を拒否し新世代で旧参照を再開しない", async () => {
  const login = identity();
  const old = await create(login);
  const pending = await create();
  const claim = await store.acquireRefresh(pending, 20, 30);
  assert.ok(claim);
  await assert.rejects(left.query("SELECT 1 FROM staff_deliberately_missing_test_relation", []));
  await assert.rejects(store.readAccess(old, 60), /recovery required/);
  await maintenance(async admin => { await admin.query(closeSql); });
  await assert.rejects(peer.readAccess(old, 60), /acceptance closed/);
  await assert.rejects(peer.revokeIdentity({ issuer, jti: "unrecorded", sid: login.sid,
    issuedAt: login.issuedAt, expiresAt: login.issuedAt + 120 }));
  await maintenance(async admin => { await admin.query(recoverSql); });
  assert.equal(await store.readAccess(old, 60), null);
  assert.equal(await peer.completeRefresh(claim, nextTokens, new Date(Date.now() + 60_000)), false);
  await assert.rejects(create(login), /Fresh authentication required/);
  const [gate] = await right.query<{ boundary: string }>(
    "SELECT authenticated_after::text AS boundary FROM auth_session_gate WHERE singleton", []);
  const boundary = Number(gate.boundary);
  await assert.rejects(create({ ...identity(), authenticatedAt: boundary, issuedAt: boundary }), /Fresh authentication required/);
  await new Promise(resolve => setTimeout(resolve, Math.max(0, (boundary + 1) * 1000 - Date.now() + 20)));
  const current = await create();
  assert.equal(await peer.readAccess(current, 60), tokens.accessToken);
});

test("DB起動時刻が異なる場合は新しい接続プールも受付を拒否する", async () => {
  const old = await create();
  await maintenance(async admin => {
    await admin.query("UPDATE auth_session_gate SET server_started_at = server_started_at - interval '1 second'");
  });
  const fresh = new StaffPostgresSessionDatabase(appUrl, fixture);
  try {
    const freshStore = new StaffSessionStore(fresh, vault, issuer);
    await assert.rejects(freshStore.readAccess(old, 60), /acceptance closed/);
    await assert.rejects(peer.readAccess(old, 60), /acceptance closed/);
    await maintenance(async admin => { await admin.query(closeSql); await admin.query(recoverSql); });
    assert.equal(await freshStore.readAccess(old, 60), null);
    assert.equal(await peer.readAccess(old, 60), null);
  } finally { await fresh.close(); }
});
