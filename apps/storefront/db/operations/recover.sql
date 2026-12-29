-- Dedicated session DB maintenance owner only. Keep external ingress stopped.
-- Even when the database was merely unreachable, assume logout events were lost.
BEGIN;
SELECT pg_advisory_xact_lock(48130, 1);
DO $session_recovery$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM auth_session_gate WHERE singleton AND NOT accepting) THEN
    RAISE EXCEPTION 'Session acceptance must be closed before recovery';
  END IF;
END;
$session_recovery$;
UPDATE auth_sessions
  SET revoked_at = clock_timestamp(), generation = generation + 1,
      refresh_claim = NULL, refresh_deadline = NULL
  WHERE revoked_at IS NULL;
UPDATE auth_session_gate
  -- Exclude the entire recovery second plus up to five seconds of IdP clock lead.
  SET authenticated_after = GREATEST(authenticated_after, floor(extract(epoch FROM clock_timestamp()))::bigint + 5),
      epoch = epoch + 1, server_started_at = pg_postmaster_start_time(), accepting = TRUE
  WHERE singleton;
COMMIT;
