import "server-only";
import { randomUUID } from "node:crypto";
import { newSessionReference, referenceHash, TokenVault, type Tokens } from "./token-vault.ts";

// Implement with the dedicated session DB pool. Each statement commits before returning;
// never invoke the IdP from inside a database transaction.
export interface SessionDatabase {
  query<Row>(sql: string, values: readonly unknown[]): Promise<readonly Row[]>;
}

type TokenRow = { generation: number; key_id: string; encrypted_tokens: string };
type RefreshClaim = Readonly<{ reference: string; generation: number; claimId: string; tokens: Tokens }>;
type VerifiedIdentity = Readonly<{ issuer: string; subject: string; sid?: string }>;

export class SessionStore {
  private readonly database: SessionDatabase;
  private readonly vault: TokenVault;

  constructor(database: SessionDatabase, vault: TokenVault) {
    this.database = database;
    this.vault = vault;
  }

  async create(identity: VerifiedIdentity, tokens: Tokens, accessExpiry: Date,
      absoluteExpiry: Date, idleSeconds: number): Promise<string> {
    const reference = newSessionReference();
    const hash = referenceHash(reference);
    const encrypted = this.vault.encrypt(hash, 0, tokens);
    await this.database.query(
      `INSERT INTO auth_sessions (reference_hash, issuer, subject, identity_session,
        key_id, encrypted_tokens, access_expires_at, absolute_expires_at, idle_expires_at)
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8,
         LEAST($8::timestamptz, statement_timestamp() + $9::integer * interval '1 second'))`,
      [hash, identity.issuer, identity.subject, identity.sid ?? null, encrypted.keyId,
        encrypted.ciphertext, accessExpiry, absoluteExpiry, idleSeconds],
    );
    return reference;
  }

  // An expired/claimed/revoked session cannot authorize a call. A missing row is not
  // proof that authentication is valid; database/decryption errors propagate.
  async readAccess(reference: string, idleSeconds: number): Promise<string | null> {
    const hash = referenceHash(reference);
    const [row] = await this.database.query<TokenRow>(
      `UPDATE auth_sessions
       SET idle_expires_at = LEAST(absolute_expires_at, statement_timestamp() + $2::integer * interval '1 second')
       WHERE reference_hash = $1 AND revoked_at IS NULL AND refresh_claim IS NULL
         AND absolute_expires_at > statement_timestamp()
         AND idle_expires_at > statement_timestamp()
         AND access_expires_at > statement_timestamp()
       RETURNING generation, key_id, encrypted_tokens`,
      [hash, idleSeconds],
    );
    return row ? this.#decrypt(hash, row).accessToken : null;
  }

  // A claim is never recycled, even after deadline or worker failure. An old refresh
  // token might already have been consumed; the user must reauthenticate instead.
  async acquireRefresh(reference: string, advanceSeconds: number, deadlineSeconds: number): Promise<RefreshClaim | null> {
    const hash = referenceHash(reference);
    const claimId = randomUUID();
    const [row] = await this.database.query<TokenRow>(
      `UPDATE auth_sessions SET refresh_claim = $2,
         refresh_deadline = statement_timestamp() + $4::integer * interval '1 second'
       WHERE reference_hash = $1 AND revoked_at IS NULL AND refresh_claim IS NULL
         AND absolute_expires_at > statement_timestamp()
         AND idle_expires_at > statement_timestamp()
         AND access_expires_at <= statement_timestamp() + $3::integer * interval '1 second'
       RETURNING generation, key_id, encrypted_tokens`,
      [hash, claimId, advanceSeconds, deadlineSeconds],
    );
    return row ? { reference, generation: row.generation, claimId, tokens: this.#decrypt(hash, row) } : null;
  }

  async completeRefresh(claim: RefreshClaim, tokens: Tokens, accessExpiry: Date): Promise<boolean> {
    const hash = referenceHash(claim.reference);
    const encrypted = this.vault.encrypt(hash, claim.generation + 1, tokens);
    const rows = await this.database.query<{ generation: number }>(
      `UPDATE auth_sessions SET generation = generation + 1, key_id = $4,
         encrypted_tokens = $5, access_expires_at = $6, refresh_claim = NULL, refresh_deadline = NULL
       WHERE reference_hash = $1 AND generation = $2 AND refresh_claim = $3
         AND revoked_at IS NULL AND refresh_deadline > statement_timestamp()
         AND absolute_expires_at > statement_timestamp() AND idle_expires_at > statement_timestamp()
       RETURNING generation`,
      [hash, claim.generation, claim.claimId, encrypted.keyId, encrypted.ciphertext, accessExpiry],
    );
    return rows.length === 1;
  }

  async revoke(reference: string): Promise<void> {
    await this.database.query(
      `UPDATE auth_sessions SET revoked_at = statement_timestamp(), generation = generation + 1
       WHERE reference_hash = $1 AND revoked_at IS NULL`,
      [referenceHash(reference)],
    );
  }

  #decrypt(hash: string, row: TokenRow): Tokens {
    return this.vault.decrypt(hash, row.generation, { keyId: row.key_id, ciphertext: row.encrypted_tokens });
  }
}
