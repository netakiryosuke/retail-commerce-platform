\getenv password PRODUCT_MASTER_PASSWORD
CREATE ROLE product_master_app LOGIN PASSWORD :'password';
REVOKE CONNECT ON DATABASE product_master FROM PUBLIC;
GRANT CONNECT, CREATE ON DATABASE product_master TO product_master_app;
GRANT CREATE ON SCHEMA public TO product_master_app;
ALTER ROLE product_master_app IN DATABASE product_master SET search_path TO product_master, public;
