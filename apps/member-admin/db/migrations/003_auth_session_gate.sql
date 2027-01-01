-- 既存 DB は管理者による復旧が済むまで受付を再開しない。
CREATE TABLE auth_session_gate (
  singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
  accepting BOOLEAN NOT NULL DEFAULT FALSE,
  epoch BIGINT NOT NULL DEFAULT 1 CHECK (epoch > 0),
  server_started_at TIMESTAMPTZ NOT NULL DEFAULT pg_postmaster_start_time()
);
INSERT INTO auth_session_gate (singleton) VALUES (TRUE);

ALTER TABLE auth_sessions
  ADD COLUMN session_epoch BIGINT NOT NULL DEFAULT 0 CHECK (session_epoch >= 0);
