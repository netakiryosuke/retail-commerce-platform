import "server-only";
import { Pool, type PoolConfig } from "pg";
import type { SessionDatabase, SessionQuery } from "./session-store.ts";

type GateRow = { accepting: boolean; epoch: string; same_server: boolean };

// Only the dedicated authentication DB connection belongs here. The
// process-local latch is additional protection for an observed outage, not an
// automatic detector of partitions that other BFFs never experienced.
export class PostgresSessionDatabase implements SessionDatabase {
  readonly #pool: Pool;
  #observedEpoch: bigint | undefined;
  #recoveryRequired = false;

  constructor(configuration: PoolConfig) {
    this.#pool = new Pool({
      max: 5,
      connectionTimeoutMillis: 3_000,
      statement_timeout: 5_000,
      ...configuration,
    });
    this.#pool.on("error", () => { this.#recoveryRequired = true; });
    // A checked-out client can emit an asynchronous error in addition to
    // rejecting its query. Listen for the lifetime of the connection.
    this.#pool.on("connect", client => {
      client.on("error", () => { this.#recoveryRequired = true; });
    });
  }

  #databaseFailure(): Error {
    this.#recoveryRequired = true;
    return new Error("Session database unavailable");
  }

  #checkGate(row: GateRow | undefined): void {
    if (!row) throw this.#databaseFailure();
    const epoch = BigInt(row.epoch);
    if (this.#recoveryRequired) {
      // If the process never knew an epoch before a failure, it cannot prove
      // recovery. Restart it only after the operator has completed recovery.
      if (this.#observedEpoch === undefined || epoch <= this.#observedEpoch) {
        throw new Error("Session recovery required");
      }
      this.#recoveryRequired = false;
    }
    this.#observedEpoch = epoch;
    if (!row.accepting || !row.same_server) throw new Error("Session acceptance closed");
  }

  async query<Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]> {
    return this.transaction(connection => connection.query<Row>(sql, values));
  }

  async transaction<T>(work: (connection: SessionQuery) => Promise<T>): Promise<T> {
    const client = await this.#pool.connect().catch(() => { throw this.#databaseFailure(); });
    let discard = false;
    // Never propagate raw PostgreSQL errors or SQL diagnostics.
    const connection: SessionQuery = {
      query: async <Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]> => {
        try {
          return (await client.query(sql, [...values])).rows as Row[];
        } catch {
          throw this.#databaseFailure();
        }
      },
    };
    try {
      await connection.query("BEGIN ISOLATION LEVEL READ COMMITTED", []);
      // The recovery operator takes the exclusive version of this lock. A
      // two-integer key has a different namespace from existing issuer locks.
      await connection.query("SELECT pg_advisory_xact_lock_shared(48130, 1)", []);
      const [gate] = await connection.query<GateRow>(
        `SELECT accepting, epoch::text, server_started_at = pg_postmaster_start_time() AS same_server
          FROM auth_session_gate WHERE singleton`, []);
      this.#checkGate(gate);
      const result = await work(connection);
      await connection.query("COMMIT", []);
      // A concurrent connection failure may have closed this process while the
      // operation was in progress. Do not return an affirmative response then.
      if (this.#recoveryRequired) throw new Error("Session recovery required");
      return result;
    } catch (error) {
      try { await client.query("ROLLBACK"); } catch { discard = true; this.#recoveryRequired = true; }
      throw error;
    } finally {
      client.release(discard);
    }
  }

  async close(): Promise<void> {
    await this.#pool.end();
  }
}
