-- Run using the storefront session DB migration role, never a business database.
CREATE TABLE auth_sessions (
  reference_hash TEXT PRIMARY KEY CHECK (length(reference_hash) = 64),
  issuer TEXT NOT NULL,
  subject TEXT NOT NULL,
  identity_session TEXT,
  key_id TEXT NOT NULL,
  encrypted_tokens TEXT NOT NULL,
  generation INTEGER NOT NULL DEFAULT 0 CHECK (generation >= 0),
  access_expires_at TIMESTAMPTZ NOT NULL,
  absolute_expires_at TIMESTAMPTZ NOT NULL,
  idle_expires_at TIMESTAMPTZ NOT NULL,
  refresh_claim UUID,
  refresh_deadline TIMESTAMPTZ,
  revoked_at TIMESTAMPTZ,
  CHECK (idle_expires_at <= absolute_expires_at),
  CHECK ((refresh_claim IS NULL) = (refresh_deadline IS NULL))
);
CREATE INDEX auth_sessions_identity_idx ON auth_sessions (issuer, subject);
CREATE INDEX auth_sessions_sid_idx ON auth_sessions (issuer, identity_session);
