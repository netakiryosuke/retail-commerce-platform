import "server-only";
import { createHash, randomUUID } from "node:crypto";
import { newSessionReference, referenceHash, TokenVault, type Tokens } from "./token-vault.ts";

// Never invoke the IdP from inside a database transaction.
export interface SessionQuery {
  query<Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]>;
}

export interface SessionDatabase extends SessionQuery {
  transaction<T>(work: (connection: SessionQuery) => Promise<T>): Promise<T>;
}

type TokenRow = { generation: number; key_id: string; encrypted_tokens: string };
type RefreshRow = TokenRow & { issuer: string; subject: string; identity_session: string | null };
export type RefreshClaim = Readonly<{ reference: string; generation: number; claimId: string; tokens: Tokens;
  identity: { issuer: string; subject: string; sid: string } }>;
type VerifiedIdentity = Readonly<{ issuer: string; subject: string; sid: string; authenticatedAt: number; issuedAt: number }>;
export type VerifiedLogout = Readonly<{ issuer: string; jti: string; issuedAt: number; expiresAt: number; sid?: string; subject?: string }>;

export class InvalidLogoutEvent extends Error {}

export class SessionStore {
  private readonly database: SessionDatabase;
  private readonly vault: TokenVault;

  constructor(database: SessionDatabase, vault: TokenVault) {
    this.database = database;
    this.vault = vault;
  }

  async create(identity: VerifiedIdentity, tokens: Tokens, accessExpiry: Date,
      absoluteExpiry: Date, idleSeconds: number): Promise<string> {
    // Both times must come from the verified ID token, never from callback arrival.
    if (!Number.isSafeInteger(identity.authenticatedAt) || !Number.isSafeInteger(identity.issuedAt) ||
        identity.authenticatedAt <= 0 || identity.authenticatedAt > identity.issuedAt) {
      throw new Error("Invalid authentication time");
    }
    const reference = newSessionReference();
    const hash = referenceHash(reference);
    const encrypted = this.vault.encrypt(hash, 0, tokens);
    await this.database.transaction(async connection => {
      await this.#lockIssuer(connection, identity.issuer);
      const [logout] = await connection.query<{ found: boolean }>(
        `SELECT EXISTS(SELECT 1 FROM auth_logout_events WHERE issuer = $1 AND
          (identity_session = $2 OR
           (identity_session IS NULL AND subject = $3 AND issued_at >= $4))) AS found`,
        [identity.issuer, identity.sid, identity.subject, identity.authenticatedAt],
      );
      if (logout?.found) throw new Error("Identity session revoked");
      const [created] = await connection.query<{ inserted: boolean }>(
        `INSERT INTO auth_sessions (reference_hash, issuer, subject, identity_session,
          key_id, encrypted_tokens, access_expires_at, absolute_expires_at, idle_expires_at, session_epoch)
         SELECT $1, $2, $3, $4, $5, $6, $7, $8,
           LEAST($8::timestamptz, clock_timestamp() + $9::integer * interval '1 second'), epoch
         FROM auth_session_gate
         WHERE singleton AND accepting AND $10::bigint > authenticated_after
           AND $11::bigint <= floor(extract(epoch FROM clock_timestamp())) + 5
         RETURNING TRUE AS inserted`,
        [hash, identity.issuer, identity.subject, identity.sid, encrypted.keyId,
          encrypted.ciphertext, accessExpiry, absoluteExpiry, idleSeconds, identity.authenticatedAt, identity.issuedAt],
      );
      if (!created?.inserted) throw new Error("Fresh authentication required");
    });
    return reference;
  }

  // An expired/claimed/revoked session cannot authorize a call. A missing row is not
  // proof that authentication is valid; database/decryption errors propagate.
  async readAccess(reference: string, idleSeconds: number, minimumValiditySeconds = 0): Promise<string | null> {
    const hash = referenceHash(reference);
    const [row] = await this.database.query<TokenRow>(
      `UPDATE auth_sessions
       SET idle_expires_at = LEAST(absolute_expires_at, clock_timestamp() + $2::integer * interval '1 second')
       WHERE reference_hash = $1 AND revoked_at IS NULL AND refresh_claim IS NULL
         AND session_epoch = (SELECT epoch FROM auth_session_gate WHERE singleton)
         AND absolute_expires_at > clock_timestamp()
         AND idle_expires_at > clock_timestamp()
         AND access_expires_at > clock_timestamp() + $3::integer * interval '1 second'
       RETURNING generation, key_id, encrypted_tokens`,
      [hash, idleSeconds, minimumValiditySeconds],
    );
    return row ? this.#decrypt(hash, row).accessToken : null;
  }

  // A claim is never recycled, even after deadline or worker failure. An old refresh
  // token might already have been consumed; the user must reauthenticate instead.
  async acquireRefresh(reference: string, advanceSeconds: number, deadlineSeconds: number): Promise<RefreshClaim | null> {
    const hash = referenceHash(reference);
    const claimId = randomUUID();
    const [row] = await this.database.query<RefreshRow>(
      `UPDATE auth_sessions SET refresh_claim = $2,
         refresh_deadline = clock_timestamp() + $4::integer * interval '1 second'
       WHERE reference_hash = $1 AND revoked_at IS NULL AND refresh_claim IS NULL
         AND session_epoch = (SELECT epoch FROM auth_session_gate WHERE singleton)
         AND absolute_expires_at > clock_timestamp()
         AND idle_expires_at > clock_timestamp()
         AND access_expires_at <= clock_timestamp() + $3::integer * interval '1 second'
       RETURNING generation, key_id, encrypted_tokens, issuer, subject, identity_session`,
      [hash, claimId, advanceSeconds, deadlineSeconds],
    );
    if (!row) return null;
    if (!row.identity_session) throw new Error("Missing identity session");
    return { reference, generation: row.generation, claimId, tokens: this.#decrypt(hash, row),
      identity: { issuer: row.issuer, subject: row.subject, sid: row.identity_session } };
  }

  // A waiter may retry the read, but never recycle an expired claim.
  async canContinue(reference: string): Promise<boolean> {
    const [row] = await this.database.query<{ active: boolean }>(
      `SELECT EXISTS(SELECT 1 FROM auth_sessions WHERE reference_hash = $1 AND revoked_at IS NULL
        AND session_epoch = (SELECT epoch FROM auth_session_gate WHERE singleton)
        AND absolute_expires_at > clock_timestamp() AND idle_expires_at > clock_timestamp()
        AND (refresh_claim IS NULL OR refresh_deadline > clock_timestamp())) AS active`,
      [referenceHash(reference)],
    );
    return row?.active === true;
  }

  async completeRefresh(claim: RefreshClaim, tokens: Tokens, accessExpiry: Date): Promise<boolean> {
    const hash = referenceHash(claim.reference);
    const encrypted = this.vault.encrypt(hash, claim.generation + 1, tokens);
    const rows = await this.database.query<{ generation: number }>(
      `UPDATE auth_sessions SET generation = generation + 1, key_id = $4,
         encrypted_tokens = $5, access_expires_at = $6, refresh_claim = NULL, refresh_deadline = NULL
       WHERE reference_hash = $1 AND generation = $2 AND refresh_claim = $3
         AND session_epoch = (SELECT epoch FROM auth_session_gate WHERE singleton)
         AND revoked_at IS NULL AND refresh_deadline > clock_timestamp()
         AND absolute_expires_at > clock_timestamp() AND idle_expires_at > clock_timestamp()
       RETURNING generation`,
      [hash, claim.generation, claim.claimId, encrypted.keyId, encrypted.ciphertext, accessExpiry],
    );
    return rows.length === 1;
  }

  async revoke(reference: string): Promise<void> {
    await this.database.query(
      `UPDATE auth_sessions SET revoked_at = clock_timestamp(), generation = generation + 1
       WHERE reference_hash = $1 AND revoked_at IS NULL`,
      [referenceHash(reference)],
    );
  }

  // Serialize only login creation and BCL within the fixed issuer. The lock is a
  // separate statement in READ COMMITTED, so pending creates cannot see an old
  // snapshot after waiting for logout. Refresh updates use their existing row CAS.
  async #lockIssuer(connection: SessionQuery, issuer: string): Promise<void> {
    await connection.query("SELECT pg_advisory_xact_lock(hashtextextended($1, 0))", [issuer]);
  }

  async revokeIdentity(event: VerifiedLogout): Promise<void> {
    if (!event.sid && !event.subject) throw new InvalidLogoutEvent("Missing logout identity");
    const jtiHash = createHash("sha256").update(event.jti).digest("hex");
    const eventHash = createHash("sha256").update(JSON.stringify([
      event.issuer, event.issuedAt, event.expiresAt, event.sid ?? null, event.subject ?? null,
    ])).digest("hex");
    await this.database.transaction(async connection => {
      await this.#lockIssuer(connection, event.issuer);
      const [existing] = await connection.query<{ event_hash: string }>(
        "SELECT event_hash FROM auth_logout_events WHERE issuer = $1 AND jti_hash = $2",
        [event.issuer, jtiHash],
      );
      if (existing) {
        if (existing.event_hash !== eventHash) throw new InvalidLogoutEvent("Conflicting logout event");
        return;
      }
      if (event.sid && event.subject) {
        const [conflict] = await connection.query<{ found: boolean }>(
          `SELECT EXISTS(SELECT 1 FROM auth_sessions WHERE issuer = $1
            AND identity_session = $2 AND subject <> $3) AS found`,
          [event.issuer, event.sid, event.subject],
        );
        if (conflict?.found) throw new InvalidLogoutEvent("Conflicting logout identity");
      }
      await connection.query(
        `INSERT INTO auth_logout_events (issuer, jti_hash, event_hash, identity_session, subject,
           issued_at, expires_at) VALUES ($1, $2, $3, $4, $5, $6, $7)`,
        [event.issuer, jtiHash, eventHash, event.sid ?? null, event.subject ?? null,
          event.issuedAt, new Date(event.expiresAt * 1000)],
      );
      await connection.query(
        `UPDATE auth_sessions SET revoked_at = clock_timestamp(), generation = generation + 1,
          refresh_claim = NULL, refresh_deadline = NULL
          WHERE issuer = $1 AND revoked_at IS NULL
          AND ($2::text IS NULL OR identity_session = $2)
          AND ($3::text IS NULL OR subject = $3)`,
        [event.issuer, event.sid ?? null, event.subject ?? null],
      );
    });
  }

  #decrypt(hash: string, row: TokenRow): Tokens {
    return this.vault.decrypt(hash, row.generation, { keyId: row.key_id, ciphertext: row.encrypted_tokens });
  }
}
