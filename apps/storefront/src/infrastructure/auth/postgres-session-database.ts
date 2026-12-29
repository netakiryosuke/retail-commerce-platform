import "server-only";
import { Pool, type PoolConfig } from "pg";
import type { SessionDatabase, SessionQuery } from "./session-store.ts";

// Only the dedicated authentication DB connection belongs here.
export class PostgresSessionDatabase implements SessionDatabase {
  readonly #pool: Pool;

  constructor(configuration: PoolConfig) {
    this.#pool = new Pool({
      max: 5,
      connectionTimeoutMillis: 3_000,
      statement_timeout: 5_000,
      ...configuration,
    });
    // An idle connection can fail after a DB outage. Nothing in memory can
    // substitute for the database. Never log the error or its SQL parameters.
    this.#pool.on("error", () => {});
  }

  async query<Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]> {
    try {
      const result = await this.#pool.query(sql, [...values]);
      return result.rows as Row[];
    } catch {
      throw new Error("Session database unavailable");
    }
  }

  async transaction<T>(work: (connection: SessionQuery) => Promise<T>): Promise<T> {
    // Explicit READ COMMITTED is required for the issuer lock's following
    // statement to observe a concurrently committed logout record.
    const client = await this.#pool.connect().catch(() => { throw new Error("Session database unavailable"); });
    let discard = false;
    try {
      await client.query("BEGIN ISOLATION LEVEL READ COMMITTED");
      const result = await work({
        async query<Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]> {
          try {
            return (await client.query(sql, [...values])).rows as Row[];
          } catch {
            throw new Error("Session database unavailable");
          }
        },
      });
      await client.query("COMMIT");
      return result;
    } catch (error) {
      try { await client.query("ROLLBACK"); } catch { discard = true; }
      // Never propagate pg diagnostics containing SQL parameters.
      if (error instanceof Error && ("code" in error || "severity" in error)) {
        throw new Error("Session database unavailable");
      }
      throw error;
    } finally {
      client.release(discard);
    }
  }

  async close(): Promise<void> {
    await this.#pool.end();
  }
}
