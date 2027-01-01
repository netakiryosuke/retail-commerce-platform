import test from "node:test";
import assert from "node:assert/strict";
import { createHash, randomBytes } from "node:crypto";
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT, type JWTPayload } from "jose";
import { StaffKeycloakTokens } from "../src/lib/auth/keycloak/staff-tokens.ts";
import { staffBackchannelLogout } from "../src/lib/auth/keycloak/staff-backchannel-logout.ts";
import { StaffSessionStore, type StaffSessionDatabase, type StaffSessionQuery } from "../src/lib/auth/session/session-store.ts";
import { StaffTokenVault } from "../src/lib/auth/session/token-vault.ts";

const issuer = "https://identity.example.test/realms/staff";
const clock = new Date("2027-01-01T00:00:00Z");
const now = Math.floor(clock.getTime() / 1000);
const keys = await generateKeyPair("RS256");
const otherKeys = await generateKeyPair("RS256");
const publicJwk = await exportJWK(keys.publicKey);
const verifier = new StaffKeycloakTokens(issuer,
  createLocalJWKSet({ keys: [{ ...publicJwk, kid: "staff-key" }] }), () => clock);
const url = "https://member-admin.example.test/api/auth/backchannel-logout";
const base: JWTPayload = {
  iss: issuer, aud: "member-admin", iat: now - 10, exp: now + 120, jti: "synthetic-logout-jti",
  events: { "http://schemas.openid.net/event/backchannel-logout": {} },
};

async function signed(fields: JWTPayload, wrongKey = false) {
  return new SignJWT(fields).setProtectedHeader({ alg: "RS256", kid: "staff-key" })
    .sign(wrongKey ? otherKeys.privateKey : keys.privateKey);
}

function form(token: string) {
  return new Request(url, { method: "POST", body: new URLSearchParams({ logout_token: token }) });
}

type Statement = Readonly<{ sql: string; values: readonly unknown[] }>;

class RecordingDatabase implements StaffSessionDatabase {
  readonly statements: Statement[] = [];
  readonly events = new Map<string, string>();
  transactions = 0;
  commits = 0;
  failCommit = false;
  identityConflict = false;

  async query<Row>(): Promise<readonly Row[]> {
    throw new Error("Logout must run in a transaction");
  }

  async transaction<T>(work: (connection: StaffSessionQuery) => Promise<T>): Promise<T> {
    this.transactions++;
    const staged = new Map(this.events);
    const connection: StaffSessionQuery = {
      query: async <Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]> => {
        this.statements.push({ sql, values });
        if (sql.includes("SELECT event_hash")) {
          const eventHash = staged.get(String(values[1]));
          return (eventHash ? [{ event_hash: eventHash }] : []) as unknown as Row[];
        }
        if (sql.includes("SELECT EXISTS") && sql.includes("subject <>")) {
          return [{ found: this.identityConflict }] as Row[];
        }
        if (sql.includes("INSERT INTO auth_logout_events")) {
          staged.set(String(values[1]), String(values[2]));
        }
        return [];
      },
    };
    const result = await work(connection);
    if (this.failCommit) throw new Error("Fixture commit unavailable");
    staged.forEach((value, key) => this.events.set(key, value));
    this.commits++;
    return result;
  }
}

function store(database: StaffSessionDatabase) {
  return new StaffSessionStore(database, new StaffTokenVault("v1", new Map([["v1", randomBytes(32)]])), issuer);
}

async function assertResponse(response: Response, status: number) {
  assert.equal(response.status, status);
  assert.equal(response.headers.get("cache-control"), "no-store");
  assert.equal(await response.text(), "");
}

test("署名済みstaff失効通知は対象主体とイベントを同一TXで確定した後だけ成功する", async () => {
  // Given
  const database = new RecordingDatabase();
  const sessionStore = store(database);
  const token = await signed({ ...base, sid: "staff-sid", sub: "staff-subject" });

  // When
  const response = await staffBackchannelLogout(form(token), verifier, sessionStore);

  // Then
  await assertResponse(response, 200);
  assert.equal(database.commits, 1);
  const insert = database.statements.find(statement => statement.sql.includes("INSERT INTO auth_logout_events"));
  const revoke = database.statements.find(statement => statement.sql.includes("UPDATE auth_sessions"));
  assert.ok(insert);
  assert.ok(revoke);
  assert.equal(insert.values[0], issuer);
  assert.equal(insert.values[1], createHash("sha256").update(String(base.jti)).digest("hex"));
  assert.deepEqual(insert.values.slice(3, 5), ["staff-sid", "staff-subject"]);
  assert.deepEqual(revoke.values, [issuer, "staff-sid", "staff-subject"]);
  assert.ok(!JSON.stringify(database.statements).includes(token));
  assert.ok(!JSON.stringify(database.statements).includes(String(base.jti)));
});

test("sidのみとsubのみの失効通知を許容し再送は追加失効せず異なる主体の同一イベントを拒否する", async () => {
  // Given
  const database = new RecordingDatabase();
  const sessionStore = store(database);
  const sid = await signed({ ...base, sid: "staff-sid" });
  const sub = await signed({ ...base, jti: "another-event", sub: "staff-subject" });
  const conflict = await signed({ ...base, sid: "other-sid" });

  // When
  const first = await staffBackchannelLogout(form(sid), verifier, sessionStore);
  const replay = await staffBackchannelLogout(form(sid), verifier, sessionStore);
  const second = await staffBackchannelLogout(form(sub), verifier, sessionStore);
  const mismatched = await staffBackchannelLogout(form(conflict), verifier, sessionStore);

  // Then
  await assertResponse(first, 200);
  await assertResponse(replay, 200);
  await assertResponse(second, 200);
  await assertResponse(mismatched, 400);
  assert.equal(database.events.size, 2);
  assert.equal(database.commits, 3);
  assert.deepEqual(database.statements.filter(statement => statement.sql.includes("UPDATE auth_sessions"))
    .map(statement => statement.values), [[issuer, "staff-sid", null], [issuer, null, "staff-subject"]]);
});

test("誤署名・顧客Realm・別client・混在audience・不正claimはDB処理前に拒否する", async () => {
  // Given
  const database = new RecordingDatabase();
  const sessionStore = store(database);
  const invalid = await Promise.all([
    signed({ ...base, sid: "sid" }, true),
    signed({ ...base, sid: "sid", iss: "https://identity.example.test/realms/customer" }),
    signed({ ...base, sid: "sid", aud: "ec-admin" }),
    signed({ ...base, sid: "sid", aud: ["member-admin", "ec-admin"] }),
    signed({ ...base }),
    signed({ ...base, sid: "sid", jti: undefined }),
    signed({ ...base, sid: "sid", nonce: null }),
    signed({ ...base, sid: "sid", events: {} }),
    signed({ ...base, sid: "sid", iat: now - 360 }),
    signed({ ...base, sid: "sid", exp: now - 60 }),
  ]);

  // When
  const responses = await Promise.all(invalid.map(token => staffBackchannelLogout(form(token), verifier, sessionStore)));

  // Then
  for (const response of responses) await assertResponse(response, 400);
  assert.equal(database.transactions, 0);
});

test("不正な形式・重複・空・上限超過・不正UTF-8のフォームを拒否する", async () => {
  // Given
  const database = new RecordingDatabase();
  const sessionStore = store(database);
  const requests = [
    new Request(url, { method: "GET" }),
    new Request(url, { method: "POST", body: "logout_token=x" }),
    new Request(url, { method: "POST", body: new URLSearchParams() }),
    form(""),
    form("not-a-jwt"),
    new Request(url, { method: "POST", body: new URLSearchParams([["logout_token", "x"], ["logout_token", "y"]]) }),
    form("x".repeat(16_384)),
    new Request(url, { method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" },
      body: Uint8Array.of(0xff) }),
  ];

  // When
  const responses = await Promise.all(requests.map(request => staffBackchannelLogout(request, verifier, sessionStore)));

  // Then
  await assertResponse(responses[0], 405);
  for (const response of responses.slice(1)) await assertResponse(response, 400);
  assert.equal(database.transactions, 0);
});

test("DBコミット障害と署名鍵取得障害は成功扱いせず内容を公開しない", async () => {
  // Given
  const database = new RecordingDatabase();
  database.failCommit = true;
  const sessionStore = store(database);
  const token = await signed({ ...base, sid: "staff-sid" });
  const unavailableVerifier = new StaffKeycloakTokens(issuer, async () => {
    throw new Error("Fixture JWKS unavailable");
  }, () => clock);

  // When
  const failedCommit = await staffBackchannelLogout(form(token), verifier, sessionStore);
  const failedJwks = await staffBackchannelLogout(form(token), unavailableVerifier, sessionStore);

  // Then
  await assertResponse(failedCommit, 503);
  await assertResponse(failedJwks, 503);
  assert.equal(database.transactions, 1);
  assert.equal(database.commits, 0);
  assert.equal(database.events.size, 0);
});

test("署名済みsidとsubの矛盾は失効記録を作らず拒否する", async () => {
  // Given
  const database = new RecordingDatabase();
  database.identityConflict = true;
  const token = await signed({ ...base, sid: "staff-sid", sub: "different-subject" });

  // When
  const response = await staffBackchannelLogout(form(token), verifier, store(database));

  // Then
  await assertResponse(response, 400);
  assert.equal(database.commits, 0);
  assert.equal(database.events.size, 0);
  assert.ok(!database.statements.some(statement => statement.sql.includes("UPDATE auth_sessions")));
});
