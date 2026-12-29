-- Gate remains CLOSED when upgrading an existing database. Explicit recovery
-- by the dedicated migration/maintenance owner is required before exposure.
CREATE TABLE auth_session_gate (
  singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
  accepting BOOLEAN NOT NULL DEFAULT FALSE,
  epoch BIGINT NOT NULL DEFAULT 1 CHECK (epoch > 0),
  server_started_at TIMESTAMPTZ NOT NULL DEFAULT pg_postmaster_start_time()
);
INSERT INTO auth_session_gate (singleton) VALUES (TRUE);

ALTER TABLE auth_sessions
  ADD COLUMN session_epoch BIGINT NOT NULL DEFAULT 0 CHECK (session_epoch >= 0);
