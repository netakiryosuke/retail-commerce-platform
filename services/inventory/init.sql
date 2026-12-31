\getenv password INVENTORY_PASSWORD
CREATE ROLE inventory_app LOGIN PASSWORD :'password';
REVOKE CONNECT ON DATABASE inventory FROM PUBLIC;
GRANT CONNECT, CREATE ON DATABASE inventory TO inventory_app;
GRANT CREATE ON SCHEMA public TO inventory_app;
ALTER ROLE inventory_app IN DATABASE inventory SET search_path TO inventory, public;
