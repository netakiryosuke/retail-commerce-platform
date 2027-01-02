-- 外部の認証入口を遮断してから専用 DB の所有者が実行する。
BEGIN;
SELECT pg_advisory_xact_lock(48130, 1);
UPDATE auth_session_gates SET accepting = FALSE WHERE singleton;
COMMIT;
