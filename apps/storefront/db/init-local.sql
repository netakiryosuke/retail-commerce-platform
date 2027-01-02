-- 新規の使い捨て環境専用。管理者で実行し、パスワードを含む SQL を出力しないこと。
\set ON_ERROR_STOP on
\if :{?app_password}
\else
  \echo 'app_password is required'
  \quit 1
\endif
CREATE ROLE storefront_auth_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD :'app_password';
CREATE DATABASE storefront_auth;
REVOKE ALL ON DATABASE storefront_auth FROM PUBLIC;
GRANT CONNECT ON DATABASE storefront_auth TO storefront_auth_app;
\connect storefront_auth
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO storefront_auth_app;
\ir migrations/001_auth_sessions.sql
\ir migrations/002_auth_logout_events.sql
\ir migrations/003_auth_session_gate.sql
\ir migrations/004_authentication_boundary.sql
\ir migrations/005_session_hash_constraints.sql
GRANT SELECT, INSERT, UPDATE ON auth_sessions TO storefront_auth_app;
GRANT SELECT, INSERT ON auth_logout_events TO storefront_auth_app;
GRANT SELECT ON auth_session_gates TO storefront_auth_app;
-- 既存 DB では旧セッションを失効させるため、close.sql と recover.sql を使う。
UPDATE auth_session_gates SET accepting = TRUE WHERE singleton;
