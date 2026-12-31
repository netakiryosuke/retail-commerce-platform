-- 新規の使い捨て環境専用。管理者で実行し、パスワードを含む SQL を出力しないこと。
\set ON_ERROR_STOP on
\getenv app_password MEMBER_ADMIN_AUTH_TEST_APP_PASSWORD
\getenv fixture_marker MEMBER_ADMIN_AUTH_TEST_MARKER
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
SELECT current_database() = 'postgres'
  AND current_user = 'member_admin_auth_owner'
  AND inet_server_addr() = '127.0.0.1'::inet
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
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO member_admin_auth_app;
\ir migrations/001_auth_sessions.sql
\ir migrations/002_auth_logout_events.sql
\ir migrations/003_auth_session_gate.sql
\ir migrations/004_authentication_boundary.sql
GRANT SELECT, INSERT, UPDATE ON auth_sessions TO member_admin_auth_app;
GRANT SELECT, INSERT ON auth_logout_events TO member_admin_auth_app;
GRANT SELECT ON auth_session_gate TO member_admin_auth_app;
-- 既存 DB では旧セッションを失効させるため、close.sql と recover.sql を使う。
CREATE TABLE staff_test_fixture_guard (marker TEXT PRIMARY KEY);
INSERT INTO staff_test_fixture_guard (marker) VALUES (:'fixture_marker');
GRANT SELECT ON staff_test_fixture_guard TO member_admin_auth_app;
UPDATE auth_session_gate SET accepting = TRUE WHERE singleton;
