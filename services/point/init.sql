\getenv password POINT_PASSWORD
CREATE ROLE point_app LOGIN PASSWORD :'password';
REVOKE CONNECT ON DATABASE point FROM PUBLIC;
GRANT CONNECT, CREATE ON DATABASE point TO point_app;
GRANT CREATE ON SCHEMA public TO point_app;
ALTER ROLE point_app IN DATABASE point SET search_path TO point, public;
