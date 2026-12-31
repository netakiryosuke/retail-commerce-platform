import "server-only";
import { Pool, type PoolConfig } from "pg";
import type { StaffSessionDatabase, StaffSessionQuery } from "./session/session-store.ts";
import { StaffRecoveryGate } from "./session/staff-recovery-gate.ts";

const DATABASE = "member_admin_auth";
const USER = "member_admin_auth_app";

function staffConnection(url: string): PoolConfig {
  try {
    const parsed = new URL(url);
    if (!["postgres:", "postgresql:"].includes(parsed.protocol) ||
        parsed.username !== USER || parsed.pathname !== "/" + DATABASE ||
        !parsed.hostname || parsed.search || parsed.hash || !parsed.password) {
      throw new Error("Invalid database configuration");
    }
    const host = parsed.hostname.replace(/^\[|\]$/g, "");
    const port = parsed.port ? Number(parsed.port) : 5432;
    const password = decodeURIComponent(parsed.password);
    if (!/^[A-Za-z0-9.:-]+$/.test(host) || !Number.isInteger(port) || port < 1 || port > 65535 ||
        !password || password.includes("\0")) {
      throw new Error("Invalid database configuration");
    }
    const loopback = host === "127.0.0.1" || host === "::1";
    return { host, port, database: DATABASE, user: USER, password, options: "-c search_path=public,pg_catalog",
      ssl: loopback ? false : { rejectUnauthorized: true }, max: 5, connectionTimeoutMillis: 3_000,
      statement_timeout: 5_000, application_name: "member-admin-auth" };
  } catch {
    throw new Error("Invalid member-admin session database configuration");
  }
}

export type StaffDatabaseFixtureProof = Readonly<{
  systemId: string; dataDirectory: string; port: number; startedAt: number; marker: string;
}>;

type GateRow = { accepting: boolean; epoch: string; same_server: boolean };

export class StaffPostgresSessionDatabase implements StaffSessionDatabase {
  readonly #pool: Pool;
  readonly #gate = new StaffRecoveryGate();
  readonly #fixture: StaffDatabaseFixtureProof | undefined;

  constructor(connectionString: string, fixture?: StaffDatabaseFixtureProof) {
    const config = staffConnection(connectionString);
    if (fixture !== undefined && (!fixture || config.host !== "127.0.0.1" || config.port !== fixture.port ||
        typeof fixture.systemId !== "string" || !/^[0-9]+$/.test(fixture.systemId) ||
        typeof fixture.dataDirectory !== "string" || !fixture.dataDirectory.startsWith("/") ||
        !Number.isSafeInteger(fixture.startedAt) || fixture.startedAt <= 0 || typeof fixture.marker !== "string" ||
        !/^[0-9a-f]{64}$/.test(fixture.marker))) {
      throw new Error("Invalid isolated staff database proof");
    }
    this.#fixture = fixture === undefined ? undefined : Object.freeze({ ...fixture });
    this.#pool = new Pool(config);
    this.#pool.on("error", () => { this.#gate.failed(); });
    this.#pool.on("connect", client => { client.on("error", () => { this.#gate.failed(); }); });
  }

  async query<Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]> {
    return this.transaction(connection => connection.query<Row>(sql, values));
  }

  async transaction<T>(work: (connection: StaffSessionQuery) => Promise<T>): Promise<T> {
    const client = await this.#pool.connect().catch(() => { throw this.#gate.failed(); });
    let discard = false;
    const connection: StaffSessionQuery = {
      query: async <Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]> => {
        try {
          return (await client.query(sql, [...values])).rows as Row[];
        } catch {
          throw this.#gate.failed();
        }
      },
    };
    try {
      await connection.query("BEGIN ISOLATION LEVEL READ COMMITTED", []);
      // A misdirected connection must not reach the shared recovery lock or session tables.
      const [identity] = await connection.query<{ allowed: boolean }>(
        `SELECT current_database() = $1 AND current_user = $2 AND session_user = $2
          AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls OR rolinherit)
          AND NOT EXISTS (SELECT 1 FROM pg_auth_members WHERE member = r.oid)
          AND (SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database()) = 'member_admin_auth_owner'
          AND current_schema() = 'public'
          AND NOT has_database_privilege(current_user, current_database(), 'CREATE,TEMP')
          AND NOT has_schema_privilege(current_user, 'public', 'CREATE')
          AND (SELECT count(*) = 3 AND bool_and(c.relkind = 'r' AND pg_get_userbyid(c.relowner) = 'member_admin_auth_owner' AND NOT pg_has_role(c.relowner, 'MEMBER')
              AND has_table_privilege(current_user, c.oid, 'SELECT')
              AND has_table_privilege(current_user, c.oid, 'INSERT') = (c.relname <> 'auth_session_gate')
              AND has_table_privilege(current_user, c.oid, 'UPDATE') = (c.relname = 'auth_sessions')
              AND NOT has_table_privilege(current_user, c.oid, 'DELETE,TRUNCATE,REFERENCES,TRIGGER'))
            FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = 'public' AND c.relname IN ('auth_sessions', 'auth_logout_events', 'auth_session_gate'))
          AS allowed FROM pg_roles r WHERE r.rolname = current_user`, [DATABASE, USER]);
      if (identity?.allowed !== true) throw this.#gate.failed();
      if (this.#fixture !== undefined) {
        const { systemId, dataDirectory, port, startedAt, marker } = this.#fixture;
        const [fixture] = await connection.query<{ allowed: boolean }>(
          "SELECT public.staff_test_fixture_matches($1,$2,$3,$4,$5) AS allowed",
          [systemId, dataDirectory, port, startedAt, marker]);
        if (fixture?.allowed !== true) throw this.#gate.failed();
      }
      await connection.query("SELECT pg_advisory_xact_lock_shared(48130, 1)", []);
      const [gate] = await connection.query<GateRow>(
        `SELECT accepting, epoch::text, server_started_at = pg_postmaster_start_time() AS same_server
          FROM public.auth_session_gate WHERE singleton`, []);
      this.#gate.observe(gate);
      const result = await work(connection);
      await connection.query("COMMIT", []);
      this.#gate.assertCommitted();
      return result;
    } catch (error) {
      try { await client.query("ROLLBACK"); } catch { discard = true; this.#gate.failed(); }
      throw error;
    } finally {
      client.release(discard);
    }
  }

  async close(): Promise<void> {
    await this.#pool.end();
  }
}
