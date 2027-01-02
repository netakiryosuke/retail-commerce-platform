-- 通信断中の失効通知が失われた可能性があるため、復旧完了まで外部の認証入口を閉じておく。
BEGIN;
DO $staff_database_guard$
BEGIN
  IF current_database() <> 'member_admin_auth' OR current_user <> 'member_admin_auth_owner' OR current_user <> (
    SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database()
  ) THEN
    RAISE EXCEPTION 'Dedicated staff database ownership required';
  END IF;
END;
$staff_database_guard$;
SELECT pg_advisory_xact_lock(48130, 1);
DO $session_recovery$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM auth_session_gates WHERE singleton AND NOT accepting) THEN
    RAISE EXCEPTION 'Session acceptance must be closed before recovery';
  END IF;
END;
$session_recovery$;
UPDATE auth_sessions
  SET revoked_at = clock_timestamp(), generation = generation + 1,
      refresh_claim = NULL, refresh_deadline = NULL
  WHERE revoked_at IS NULL;
UPDATE auth_session_gates
  -- 復旧と同じ秒の認証と、IdP の時計が最大 5 秒進んだ場合の旧認証を除外する。
  SET authenticated_after = GREATEST(authenticated_after, floor(extract(epoch FROM clock_timestamp()))::bigint + 5),
      epoch = epoch + 1, server_started_at = pg_postmaster_start_time(), accepting = TRUE
  WHERE singleton;
COMMIT;
