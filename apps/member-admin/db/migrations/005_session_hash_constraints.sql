BEGIN;
DO $database_guard$
BEGIN
  IF current_database() <> 'member_admin_auth' OR current_user <> 'member_admin_auth_owner'
     OR current_user <> (SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database()) THEN
    RAISE EXCEPTION 'Dedicated session database ownership required';
  END IF;
END;
$database_guard$;
SELECT pg_advisory_xact_lock(48130, 1);
LOCK TABLE auth_sessions, auth_logout_events, auth_session_gate IN ACCESS EXCLUSIVE MODE;

DO $phase1$
DECLARE
  relation_privileges JSONB;
  previous_indexes JSONB;
  invalid_references BIGINT;
  invalid_events BIGINT;
BEGIN
  IF (SELECT count(*) FROM auth_session_gate) <> 1
     OR NOT EXISTS (SELECT 1 FROM auth_session_gate WHERE singleton AND NOT accepting) THEN
    RAISE EXCEPTION 'Session acceptance must be closed before migration';
  END IF;

  SELECT count(*) INTO invalid_references FROM auth_sessions
    WHERE length(reference_hash) <> 64 OR reference_hash COLLATE "C" !~ '^[0-9a-f]{64}$';
  SELECT count(*) INTO invalid_events FROM auth_logout_events
    WHERE length(jti_hash) <> 64 OR jti_hash COLLATE "C" !~ '^[0-9a-f]{64}$'
       OR length(event_hash) <> 64 OR event_hash COLLATE "C" !~ '^[0-9a-f]{64}$';
  IF invalid_references <> 0 OR invalid_events <> 0 THEN
    RAISE EXCEPTION 'Invalid session hash rows: %, logout hash rows: %', invalid_references, invalid_events;
  END IF;

  SELECT jsonb_agg(jsonb_build_array(oid, relowner, relacl) ORDER BY oid)
    INTO relation_privileges FROM pg_catalog.pg_class
    WHERE oid IN ('auth_sessions'::regclass, 'auth_logout_events'::regclass, 'auth_session_gate'::regclass);
  SELECT jsonb_agg(jsonb_build_array(c.relname, i.indisvalid, i.indisready) ORDER BY c.relname)
    INTO previous_indexes FROM pg_catalog.pg_index i JOIN pg_catalog.pg_class c ON c.oid = i.indexrelid
    WHERE i.indrelid IN ('auth_sessions'::regclass, 'auth_logout_events'::regclass, 'auth_session_gate'::regclass);

  ALTER TABLE auth_session_gate RENAME TO auth_session_gates;
  ALTER TABLE auth_sessions
    ALTER COLUMN reference_hash TYPE VARCHAR(64),
    ADD CONSTRAINT auth_sessions_reference_hash_format CHECK (
      length(reference_hash) = 64 AND reference_hash COLLATE "C" ~ '^[0-9a-f]{64}$');
  ALTER TABLE auth_logout_events
    ALTER COLUMN jti_hash TYPE VARCHAR(64),
    ALTER COLUMN event_hash TYPE VARCHAR(64),
    ADD CONSTRAINT auth_logout_events_jti_hash_format CHECK (
      length(jti_hash) = 64 AND jti_hash COLLATE "C" ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT auth_logout_events_event_hash_format CHECK (
      length(event_hash) = 64 AND event_hash COLLATE "C" ~ '^[0-9a-f]{64}$');

  IF relation_privileges IS DISTINCT FROM (
    SELECT jsonb_agg(jsonb_build_array(oid, relowner, relacl) ORDER BY oid)
      FROM pg_catalog.pg_class
      WHERE oid IN ('auth_sessions'::regclass, 'auth_logout_events'::regclass, 'auth_session_gates'::regclass)
  ) OR previous_indexes IS DISTINCT FROM (
    SELECT jsonb_agg(jsonb_build_array(c.relname, i.indisvalid, i.indisready) ORDER BY c.relname)
      FROM pg_catalog.pg_index i JOIN pg_catalog.pg_class c ON c.oid = i.indexrelid
      WHERE i.indrelid IN ('auth_sessions'::regclass, 'auth_logout_events'::regclass, 'auth_session_gates'::regclass)
  ) THEN
    RAISE EXCEPTION 'Session schema ownership, ACL or indexes changed';
  END IF;
END;
$phase1$;
COMMIT;
