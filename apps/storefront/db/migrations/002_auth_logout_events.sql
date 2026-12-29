-- Durable BCL replay and late-login denial records. Never store the logout JWT.
CREATE TABLE auth_logout_events (
  issuer TEXT NOT NULL,
  jti_hash TEXT NOT NULL CHECK (length(jti_hash) = 64),
  event_hash TEXT NOT NULL CHECK (length(event_hash) = 64),
  identity_session TEXT,
  subject TEXT,
  issued_at BIGINT NOT NULL,
  expires_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (issuer, jti_hash),
  CHECK (identity_session IS NOT NULL OR subject IS NOT NULL)
);
CREATE INDEX auth_logout_events_sid_idx ON auth_logout_events (issuer, identity_session);
CREATE INDEX auth_logout_events_subject_idx ON auth_logout_events (issuer, subject, issued_at);
