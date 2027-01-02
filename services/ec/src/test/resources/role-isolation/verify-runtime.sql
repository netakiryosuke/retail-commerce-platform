SELECT current_setting('ec.role_fixture_marker', true) = :'fixture_marker'
    AND :'fixture_marker' ~ '^[0-9a-f]{64}$' AS fixture_verified
\gset
\if :fixture_verified
\else
SELECT 1 / 0;
\endif
BEGIN;
DO $app_guard$
BEGIN
    IF current_database() <> 'ec' OR current_user <> 'ec_app' OR session_user <> 'ec_app'
        OR current_schema() <> 'ec'
        OR EXISTS (
            SELECT 1 FROM pg_roles WHERE rolname = current_user
                AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        )
        OR pg_has_role(current_user, 'ec_owner', 'MEMBER')
        OR has_database_privilege(current_user, 'ec', 'CREATE')
        OR has_database_privilege(current_user, 'ec', 'TEMP')
        OR has_schema_privilege(current_user, 'ec', 'CREATE')
        OR has_schema_privilege(current_user, 'public', 'CREATE')
        OR has_table_privilege(current_user, (SELECT c.oid FROM pg_class c INNER JOIN pg_namespace n ON c.relnamespace = n.oid
            WHERE n.nspname = 'public' AND c.relname = 'flyway_schema_history'), 'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
        OR has_table_privilege(current_user, 'ec.carts', 'DELETE,TRUNCATE,REFERENCES,TRIGGER')
        OR has_table_privilege(current_user, 'ec.cart_items', 'TRUNCATE,REFERENCES,TRIGGER')
        OR has_table_privilege(current_user, 'ec.cart_claims', 'UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
        OR has_table_privilege(current_user, 'ec.member_trade_gates', 'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,MAINTAIN')
        OR NOT has_schema_privilege(current_user, 'ec', 'USAGE') THEN
        RAISE EXCEPTION 'Disposable EC runtime fixture verification failed';
    END IF;
    BEGIN
        CREATE TABLE ec.denied_runtime_fixture (id INTEGER);
        RAISE EXCEPTION 'Runtime unexpectedly permitted DDL';
    EXCEPTION
        WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        PERFORM version FROM public.flyway_schema_history;
        RAISE EXCEPTION 'Runtime unexpectedly permitted Flyway history read';
    EXCEPTION
        WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        UPDATE public.flyway_schema_history SET success = success WHERE FALSE;
        RAISE EXCEPTION 'Runtime unexpectedly permitted Flyway history update';
    EXCEPTION
        WHEN insufficient_privilege THEN NULL;
    END;
    INSERT INTO ec.carts (id, version, created_at, updated_at, state)
    VALUES ('11111111-1111-4111-8111-111111111111', 0, TIMESTAMPTZ '2027-01-01 00:00:00+00',
            TIMESTAMPTZ '2027-01-01 00:00:00+00', 'ACTIVE');
    UPDATE ec.carts SET version = 1, updated_at = TIMESTAMPTZ '2027-01-01 00:00:01+00'
    WHERE id = '11111111-1111-4111-8111-111111111111';
    IF (SELECT version FROM ec.carts WHERE id = '11111111-1111-4111-8111-111111111111') IS DISTINCT FROM 1 THEN
        RAISE EXCEPTION 'Runtime own-cart update verification failed';
    END IF;
    BEGIN
        DELETE FROM ec.carts WHERE FALSE;
        RAISE EXCEPTION 'Runtime unexpectedly permitted cart delete';
    EXCEPTION
        WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        TRUNCATE ec.cart_claims;
        RAISE EXCEPTION 'Runtime unexpectedly permitted cart truncate';
    EXCEPTION
        WHEN insufficient_privilege THEN NULL;
    END;
    INSERT INTO ec.cart_items (cart_id, sku_id, quantity, line_version)
    VALUES ('11111111-1111-4111-8111-111111111111', '22222222-2222-4222-8222-222222222222', 1, 0);
    UPDATE ec.cart_items
    SET quantity = 2, line_version = 1
    WHERE cart_id = '11111111-1111-4111-8111-111111111111'
        AND sku_id = '22222222-2222-4222-8222-222222222222';
    IF (SELECT quantity FROM ec.cart_items
        WHERE cart_id = '11111111-1111-4111-8111-111111111111'
            AND sku_id = '22222222-2222-4222-8222-222222222222') IS DISTINCT FROM 2 THEN
        RAISE EXCEPTION 'Runtime own-table fixture write verification failed';
    END IF;
    DELETE FROM ec.cart_items
    WHERE cart_id = '11111111-1111-4111-8111-111111111111'
        AND sku_id = '22222222-2222-4222-8222-222222222222';
    IF EXISTS (SELECT 1 FROM ec.cart_items
        WHERE cart_id = '11111111-1111-4111-8111-111111111111') THEN
        RAISE EXCEPTION 'Runtime own-table fixture delete verification failed';
    END IF;
    INSERT INTO ec.cart_claims (claim_id, cart_id, member_id, claimed_at)
    VALUES ('33333333-3333-4333-8333-333333333333', '11111111-1111-4111-8111-111111111111',
            '44444444-4444-4444-8444-444444444444', TIMESTAMPTZ '2027-01-01 00:00:00+00');
    IF NOT EXISTS (SELECT 1 FROM ec.cart_claims WHERE claim_id = '33333333-3333-4333-8333-333333333333') THEN
        RAISE EXCEPTION 'Runtime own-table fixture claim verification failed';
    END IF;
END;
$app_guard$;
ROLLBACK;
DO $rollback_guard$
BEGIN
    IF EXISTS (SELECT 1 FROM ec.carts)
        OR EXISTS (SELECT 1 FROM ec.cart_items)
        OR EXISTS (SELECT 1 FROM ec.cart_claims)
        OR to_regclass('ec.denied_runtime_fixture') IS NOT NULL THEN
        RAISE EXCEPTION 'Disposable EC runtime fixture rollback verification failed';
    END IF;
END;
$rollback_guard$;
