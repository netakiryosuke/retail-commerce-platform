import test from "node:test";
import assert from "node:assert/strict";
import { randomBytes, createHash } from "node:crypto";
import { StaffSessionStore, InvalidStaffLogoutEvent, type StaffSessionDatabase, type StaffSessionQuery } from "../src/lib/auth/session/session-store.ts";
import { StaffTokenVault, newSessionReference, referenceHash } from "../src/lib/auth/session/token-vault.ts";
import type { VerifiedStaffIdentity } from "../src/lib/auth/keycloak/staff-tokens.ts";

const issuer = "https://identity.example.test/realms/staff";
const tokens = { accessToken: "example-access", refreshToken: "example-refresh", idToken: "example-id" };
const vault = new StaffTokenVault("v1", new Map([["v1", randomBytes(32)]]));
const reference = newSessionReference();
const hash = referenceHash(reference);
const identity: VerifiedStaffIdentity = {
  issuer, subject: "staff-subject", sid: "staff-sid", authenticatedAt: 100, issuedAt: 110,
  roles: ["search"], accessExpiry: new Date(200_000),
};

type Statement = { sql: string; values: readonly unknown[] };
class RecordingDatabase implements StaffSessionDatabase {
  statements: Statement[] = [];
  transactions = 0;
  private readonly result: (sql: string, values: readonly unknown[]) => readonly unknown[];
  constructor(result: (sql: string, values: readonly unknown[]) => readonly unknown[]) {
    this.result = result;
  }
  async query<Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]> {
    this.statements.push({ sql, values });
    return this.result(sql, values) as Row[];
  }
  async transaction<T>(work: (connection: StaffSessionQuery) => Promise<T>): Promise<T> {
    this.transactions++;
    return work(this);
  }
}

test("会員管理セッション生成はDB世代・失効照合を経て参照ハッシュと暗号文のみ保存する", async () => {
  const db = new RecordingDatabase(sql => sql.includes("INSERT INTO auth_sessions") ? [{ inserted: true }] : []);
  const store = new StaffSessionStore(db, vault, issuer);
  const created = await store.create(identity, tokens, new Date(300_000), 60);
  assert.equal(db.transactions, 1);
  assert.match(db.statements[0].sql, /pg_advisory_xact_lock/);
  assert.match(db.statements[1].sql, /auth_logout_events/);
  const insert = db.statements[2];
  assert.match(insert.sql, /accepting AND \$10::bigint > authenticated_after/);
  assert.equal(insert.values[0], referenceHash(created));
  assert.equal(insert.values[1], issuer);
  assert.equal(insert.values[6], identity.accessExpiry);
  assert.deepEqual(insert.values.slice(9), [identity.authenticatedAt, identity.issuedAt]);
  assert.deepEqual(vault.decrypt(referenceHash(created), 0,
    { keyId: String(insert.values[4]), ciphertext: String(insert.values[5]) }), tokens);
  for (const secret of [created, ...Object.values(tokens)]) assert.ok(!JSON.stringify(insert.values).includes(secret));
  await assert.rejects(store.create({ ...identity, issuer: "https://identity.example.test/realms/customer" }, tokens, new Date(), 60));
  assert.equal(db.statements.length, 3);
});

test("更新・失効は専用issuerと世代・更新権を照合し遅延更新を成功扱いしない", async () => {
  const encrypted = vault.encrypt(hash, 0, tokens);
  const db = new RecordingDatabase(sql => sql.includes("SET refresh_claim =") ? [{
    generation: 0, key_id: encrypted.keyId, encrypted_tokens: encrypted.ciphertext,
    issuer, subject: identity.subject, identity_session: identity.sid,
  }] : []);
  const store = new StaffSessionStore(db, vault, issuer);
  assert.equal(await store.readAccess(reference, 60), null);
  const claim = await store.acquireRefresh(reference, 10, 15);
  assert.ok(claim);
  assert.deepEqual(claim.tokens, tokens);
  await store.revoke(reference);
  assert.equal(await store.completeRefresh(claim, tokens, new Date()), false);
  assert.match(db.statements[0].sql, /issuer = \$4/);
  assert.match(db.statements[1].sql, /issuer = \$5.*refresh_claim IS NULL/);
  assert.match(db.statements[2].sql, /issuer = \$2/);
  assert.match(db.statements[3].sql, /generation = \$2 AND refresh_claim = \$3 AND issuer = \$7/);
  assert.match(db.statements[3].sql, /revoked_at IS NULL AND refresh_deadline > clock_timestamp/);
  for (const statement of db.statements) assert.equal(statement.values.at(-1), issuer);
});

test("BCLはハッシュ化イベントと対象失効を同一TXで確定し重複と競合を区別する", async () => {
  let saved: string | undefined;
  const db = new RecordingDatabase((sql, values) => {
    if (sql.includes("SELECT event_hash") && saved) return [{ event_hash: saved }];
    if (sql.includes("INSERT INTO auth_logout_events")) saved = String(values[2]);
    return [];
  });
  const store = new StaffSessionStore(db, vault, issuer);
  const event = { issuer, jti: "opaque-jti", sid: identity.sid, subject: identity.subject, issuedAt: 120, expiresAt: 180 };
  await store.revokeIdentity(event);
  const insert = db.statements.find(statement => statement.sql.includes("INSERT INTO auth_logout_events"));
  assert.ok(insert);
  assert.equal(insert.values[1], createHash("sha256").update(event.jti).digest("hex"));
  assert.ok(!JSON.stringify(insert.values).includes(event.jti));
  assert.match(db.statements.at(-1)!.sql, /refresh_claim = NULL/);
  const firstCount = db.statements.length;
  await store.revokeIdentity(event);
  assert.equal(db.statements.length, firstCount + 2);
  await assert.rejects(store.revokeIdentity({ ...event, subject: "another-subject" }), InvalidStaffLogoutEvent);
  const before = db.statements.length;
  await assert.rejects(store.revokeIdentity({ ...event, issuer: "https://identity.example.test/realms/customer" }), InvalidStaffLogoutEvent);
  await assert.rejects(store.revokeIdentity({ issuer, jti: "missing", issuedAt: 120, expiresAt: 180 }), InvalidStaffLogoutEvent);
  assert.equal(db.statements.length, before);
});

test("停止ゲート・既存失効・DB障害ではセッションや失効の成功を返さない", async () => {
  const closed = new StaffSessionStore(new RecordingDatabase(() => []), vault, issuer);
  await assert.rejects(closed.create(identity, tokens, new Date(), 60));
  const revoked = new StaffSessionStore(new RecordingDatabase(sql => sql.includes("auth_logout_events") ? [{ found: true }] : []), vault, issuer);
  await assert.rejects(revoked.create(identity, tokens, new Date(), 60));
  const failed = new StaffSessionStore(new RecordingDatabase(() => { throw new Error("Database unavailable"); }), vault, issuer);
  await assert.rejects(failed.readAccess(reference, 60));
  await assert.rejects(failed.revoke(reference));
  await assert.rejects(failed.revokeIdentity({ issuer, sid: identity.sid, jti: "event", issuedAt: 120, expiresAt: 180 }));
});
