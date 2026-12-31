\getenv app_password PRODUCT_MASTER_PASSWORD
\getenv owner_password PRODUCT_MASTER_OWNER_PASSWORD
\getenv cleanup_password PRODUCT_MASTER_CLEANUP_PASSWORD
CREATE ROLE product_master_owner LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'owner_password';
CREATE ROLE product_master_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'app_password';
CREATE ROLE product_master_cleanup LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'cleanup_password';
ALTER DATABASE product_master OWNER TO product_master_owner;
REVOKE ALL ON DATABASE product_master FROM PUBLIC;
GRANT CONNECT ON DATABASE product_master TO product_master_app, product_master_cleanup;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO product_master_owner;
ALTER ROLE product_master_owner IN DATABASE product_master SET search_path TO product_master, public;
ALTER ROLE product_master_app IN DATABASE product_master SET search_path TO product_master, public;
ALTER ROLE product_master_cleanup IN DATABASE product_master SET search_path TO product_master, public;
