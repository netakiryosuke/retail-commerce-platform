-- Run only as the dedicated session DB maintenance owner after external
-- authentication ingress is stopped. App role has no gate UPDATE permission.
BEGIN;
SELECT pg_advisory_xact_lock(48130, 1);
UPDATE auth_session_gate SET accepting = FALSE WHERE singleton;
COMMIT;
