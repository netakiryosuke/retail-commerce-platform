-- Existing stores require operator recovery before accepting another login.
BEGIN;
SELECT pg_advisory_xact_lock(48130, 1);
ALTER TABLE auth_session_gate
  ADD COLUMN authenticated_after BIGINT NOT NULL DEFAULT 0 CHECK (authenticated_after >= 0);
UPDATE auth_session_gate SET accepting = FALSE WHERE singleton;
COMMIT;
