-- 新規の使い捨て環境専用。管理者で実行し、パスワードを含む SQL を出力しないこと。
\set ON_ERROR_STOP on
\getenv app_password MEMBER_ADMIN_AUTH_TEST_APP_PASSWORD
\getenv fixture_marker MEMBER_ADMIN_AUTH_TEST_MARKER
\getenv fixture_system_id MEMBER_ADMIN_AUTH_TEST_SYSTEM_ID
\getenv fixture_data_directory MEMBER_ADMIN_AUTH_TEST_DATA_DIRECTORY
\getenv fixture_port MEMBER_ADMIN_AUTH_TEST_PORT
\getenv fixture_started_at MEMBER_ADMIN_AUTH_TEST_STARTED_AT
\if :{?app_password}
\else
  \echo 'app_password is required'
  \quit 1
\endif
\if :{?fixture_marker}
\else
  \echo 'fixture_marker is required'
  \quit 1
\endif
\if :{?fixture_system_id}
\else
  \quit 1
\endif
\if :{?fixture_data_directory}
\else
  \quit 1
\endif
\if :{?fixture_port}
\else
  \quit 1
\endif
\if :{?fixture_started_at}
\else
  \quit 1
\endif
SELECT current_database() = 'postgres'
  AND current_user = 'member_admin_auth_owner'
  AND inet_server_addr() = '127.0.0.1'::inet
  AND session_user = 'member_admin_auth_owner'
  AND inet_server_port() = :'fixture_port'::integer
  AND (SELECT system_identifier::text FROM pg_catalog.pg_control_system()) = :'fixture_system_id'
  AND current_setting('data_directory') = :'fixture_data_directory'
  AND floor(extract(epoch FROM pg_postmaster_start_time()))::bigint = :'fixture_started_at'::bigint
  AND :'fixture_system_id' ~ '^[0-9]+$'
  AND :'fixture_data_directory' LIKE '/%'
  AND NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'member_admin_auth')
  AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'member_admin_auth_app')
  AND length(:'app_password') > 0
  AND :'fixture_marker' ~ '^[0-9a-f]{64}$' AS isolated_fixture \gset
\if :isolated_fixture
\else
  \echo 'Isolated local staff database initialization required'
  \quit 1
\endif
CREATE ROLE member_admin_auth_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD :'app_password';
CREATE DATABASE member_admin_auth;
REVOKE ALL ON DATABASE member_admin_auth FROM PUBLIC;
GRANT CONNECT ON DATABASE member_admin_auth TO member_admin_auth_app;
\connect member_admin_auth
SELECT current_database() = 'member_admin_auth'
  AND current_user = 'member_admin_auth_owner'
  AND (SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database()) = current_user
  AND inet_server_addr() = '127.0.0.1'::inet
  AND session_user = 'member_admin_auth_owner'
  AND inet_server_port() = :'fixture_port'::integer
  AND (SELECT system_identifier::text FROM pg_catalog.pg_control_system()) = :'fixture_system_id'
  AND current_setting('data_directory') = :'fixture_data_directory'
  AND floor(extract(epoch FROM pg_postmaster_start_time()))::bigint = :'fixture_started_at'::bigint AS isolated_fixture \gset
\if :isolated_fixture
\else
  \echo 'Staff fixture connection identity changed'
  \quit 1
\endif
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO member_admin_auth_app;
\ir migrations/001_auth_sessions.sql
\ir migrations/002_auth_logout_events.sql
\ir migrations/003_auth_session_gate.sql
\ir migrations/004_authentication_boundary.sql
\ir migrations/005_session_hash_constraints.sql
GRANT SELECT, INSERT, UPDATE ON auth_sessions TO member_admin_auth_app;
GRANT SELECT, INSERT ON auth_logout_events TO member_admin_auth_app;
GRANT SELECT ON auth_session_gates TO member_admin_auth_app;
-- 既存 DB では旧セッションを失効させるため、close.sql と recover.sql を使う。
BEGIN;
CREATE TABLE staff_test_fixture_guard (marker TEXT PRIMARY KEY);
INSERT INTO staff_test_fixture_guard (marker) VALUES (:'fixture_marker');
CREATE FUNCTION public.staff_test_fixture_matches(expected_system_id TEXT, expected_data TEXT,
    expected_port INTEGER, expected_start BIGINT, expected_marker TEXT)
RETURNS BOOLEAN LANGUAGE SQL STABLE SECURITY DEFINER SET search_path = pg_catalog AS $proof$
  SELECT current_database() = 'member_admin_auth'
    AND current_user = 'member_admin_auth_owner'
    AND session_user IN ('member_admin_auth_owner', 'member_admin_auth_app')
    AND inet_server_addr() = '127.0.0.1'::inet AND inet_server_port() = expected_port
    AND (SELECT system_identifier::text FROM pg_catalog.pg_control_system()) = expected_system_id
    AND current_setting('data_directory') = expected_data
    AND floor(extract(epoch FROM pg_postmaster_start_time()))::bigint = expected_start
    AND EXISTS (SELECT 1 FROM public.staff_test_fixture_guard WHERE marker = expected_marker)
$proof$;
REVOKE ALL ON FUNCTION public.staff_test_fixture_matches(TEXT,TEXT,INTEGER,BIGINT,TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.staff_test_fixture_matches(TEXT,TEXT,INTEGER,BIGINT,TEXT) TO member_admin_auth_app;
SELECT (SELECT count(*) = 4 AND bool_and(pg_get_userbyid(c.relowner) = 'member_admin_auth_owner')
  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  WHERE n.nspname = 'public' AND c.relname IN ('auth_sessions', 'auth_logout_events', 'auth_session_gates', 'staff_test_fixture_guard'))
  AND NOT has_database_privilege('member_admin_auth_app', current_database(), 'CREATE,TEMP')
  AND NOT has_schema_privilege('member_admin_auth_app', 'public', 'CREATE')
  AND NOT has_table_privilege('member_admin_auth_app', 'public.staff_test_fixture_guard', 'SELECT,INSERT,UPDATE,DELETE,TRUNCATE')
  AND has_table_privilege('member_admin_auth_app', 'public.auth_sessions', 'SELECT')
  AND has_table_privilege('member_admin_auth_app', 'public.auth_sessions', 'INSERT')
  AND has_table_privilege('member_admin_auth_app', 'public.auth_sessions', 'UPDATE')
  AND has_table_privilege('member_admin_auth_app', 'public.auth_logout_events', 'SELECT')
  AND has_table_privilege('member_admin_auth_app', 'public.auth_logout_events', 'INSERT')
  AND NOT has_table_privilege('member_admin_auth_app', 'public.auth_logout_events', 'UPDATE,DELETE,TRUNCATE')
  AND has_table_privilege('member_admin_auth_app', 'public.auth_session_gates', 'SELECT')
  AND NOT has_table_privilege('member_admin_auth_app', 'public.auth_session_gates', 'INSERT,UPDATE,DELETE,TRUNCATE')
  AS fixture_acl \gset
\if :fixture_acl
\else
  \echo 'Staff fixture ownership or ACL mismatch'
  \quit 1
\endif
UPDATE auth_session_gates SET accepting = TRUE WHERE singleton;
COMMIT;
