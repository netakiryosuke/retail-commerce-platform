SELECT current_setting('ec.role_fixture_marker', true) = :'fixture_marker'
    AND :'fixture_marker' ~ '^[0-9a-f]{64}$' AS fixture_verified
\gset
\if :fixture_verified
\else
SELECT 1 / 0;
\endif
BEGIN;
DO $owner_guard$
BEGIN
    IF current_database() <> 'ec' OR current_user <> 'ec_owner' OR session_user <> 'ec_owner'
        OR NOT EXISTS (
            SELECT 1 FROM pg_database
            WHERE datname = current_database() AND datdba = (SELECT oid FROM pg_roles WHERE rolname = current_user)
        )
        OR NOT EXISTS (
            SELECT 1 FROM pg_namespace
            WHERE nspname = 'ec' AND nspowner = (SELECT oid FROM pg_roles WHERE rolname = current_user)
        )
        OR EXISTS (
            SELECT 1 FROM pg_roles
            WHERE rolname IN ('ec_owner', 'ec_app')
                AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        )
        OR EXISTS (
            SELECT 1 FROM pg_auth_members INNER JOIN pg_roles ON pg_auth_members.member = pg_roles.oid
            WHERE rolname IN ('ec_owner', 'ec_app')
        )
        OR (SELECT COUNT(*) FROM pg_tables
            WHERE schemaname = 'ec' AND tablename IN ('carts', 'cart_items', 'cart_claims', 'member_trade_gates')
                AND tableowner = current_user) <> 4
        OR NOT EXISTS (
            SELECT 1 FROM pg_tables WHERE schemaname = 'public' AND tablename = 'flyway_schema_history'
                AND tableowner = current_user
        )
        OR (SELECT COUNT(*) FROM public.flyway_schema_history) <> 6
        OR (SELECT COUNT(*) FROM public.flyway_schema_history
            WHERE installed_by = current_user AND success
                AND ((version = '1' AND script = 'V1__create_service_schema.sql')
                    OR (version = '2' AND script = 'V2__create_cart_tables.sql')
                    OR (version = '3' AND script = 'V3__create_member_trade_gates.sql')
                    OR (version = '4' AND script = 'V4__create_checkout_order_tables.sql')
                    OR (version = '5' AND script = 'V5__create_catalog_tables.sql')
                    OR (version = '6' AND script = 'V6__create_operation_result_tables.sql'))) <> 6 THEN
        RAISE EXCEPTION 'Disposable EC owner fixture verification failed';
    END IF;
END;
$owner_guard$;

REVOKE ALL ON SCHEMA ec FROM PUBLIC, ec_app;
REVOKE ALL ON TABLE ec.carts, ec.cart_items, ec.cart_claims, ec.member_trade_gates FROM PUBLIC, ec_app;
REVOKE ALL ON TABLE public.flyway_schema_history FROM PUBLIC, ec_app;
GRANT USAGE ON SCHEMA ec TO ec_app;
GRANT SELECT, INSERT, UPDATE ON TABLE ec.carts TO ec_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE ec.cart_items TO ec_app;
GRANT SELECT, INSERT ON TABLE ec.cart_claims TO ec_app;
COMMIT;
