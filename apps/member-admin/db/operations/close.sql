-- 外部の認証入口を遮断してから専用 DB の所有者が実行する。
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
UPDATE auth_session_gates SET accepting = FALSE WHERE singleton;
COMMIT;
