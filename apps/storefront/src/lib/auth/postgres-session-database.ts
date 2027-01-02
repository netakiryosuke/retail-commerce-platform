import "server-only";
import { Pool, type PoolConfig } from "pg";
import type { SessionDatabase, SessionQuery } from "./session/session-store.ts";

type GateRow = { accepting: boolean; epoch: string; same_server: boolean };

// このプロセスが観測していない通信断は検知できないため、復旧時は全 BFF の入口を遮断する。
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
    // 借用中の接続ではクエリの失敗とは別に非同期エラーが届くことがある。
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
      // 障害前の世代が不明な場合は復旧を証明できないため、管理復旧後に再起動する。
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
      // 発行元別のロックと衝突しないよう、復旧用には整数 2 個のキーを使う。
      await connection.query("SELECT pg_advisory_xact_lock_shared(48130, 1)", []);
      const [gate] = await connection.query<GateRow>(
        `SELECT accepting, epoch::text, server_started_at = pg_postmaster_start_time() AS same_server
          FROM auth_session_gates WHERE singleton`, []);
      this.#checkGate(gate);
      const result = await work(connection);
      await connection.query("COMMIT", []);
      // 処理中に別の接続で障害を検知した場合も成功を返さない。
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
