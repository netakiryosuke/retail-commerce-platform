-- For a NEW dedicated local development / test PostgreSQL instance only.
-- Run via psql as the instance administrator; application role is not the owner.
-- Set app_password via psql variable and do not use --echo-all.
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
GRANT SELECT, INSERT, UPDATE ON auth_sessions TO storefront_auth_app;
GRANT SELECT, INSERT ON auth_logout_events TO storefront_auth_app;
GRANT SELECT ON auth_session_gate TO storefront_auth_app;
-- New empty test/development DB only. Upgrades must use operations/close.sql and recover.sql.
UPDATE auth_session_gate SET accepting = TRUE WHERE singleton;
