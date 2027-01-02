\set ON_ERROR_STOP on
BEGIN;
-- このSQLはsmoke.shが所有を確認して目印を設定した新規DBだけで実行する。
SELECT current_database() = 'ec' AND current_user = 'ec_app'
    AND session_user = 'ec_app' AND current_schema() = 'ec'
    AND current_setting('application_name') = :'fixture_name'
    AND inet_server_addr() = CAST(:'fixture_address' AS inet) AND inet_server_port() = 5432
    AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user
        AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
    AND (SELECT COUNT(*) FROM public.flyway_schema_history) = 6
    AND (SELECT COUNT(*) FROM public.flyway_schema_history WHERE success AND installed_by = current_user
        AND ((version = '1' AND script = 'V1__create_service_schema.sql')
            OR (version = '2' AND script = 'V2__create_cart_tables.sql')
            OR (version = '3' AND script = 'V3__create_member_trade_gates.sql')
            OR (version = '4' AND script = 'V4__create_checkout_order_tables.sql')
            OR (version = '5' AND script = 'V5__create_catalog_tables.sql')
            OR (version = '6' AND script = 'V6__create_operation_result_tables.sql'))) = 6
    AND (SELECT COUNT(*) FROM ec.cart_ci_fixture_guard) = 1
    AND EXISTS (SELECT 1 FROM ec.cart_ci_fixture_guard WHERE marker = :'fixture_marker')
    AND NOT EXISTS (SELECT 1 FROM ec.carts)
    AND NOT EXISTS (SELECT 1 FROM ec.cart_items)
    AND NOT EXISTS (SELECT 1 FROM ec.cart_claims)
    AND NOT EXISTS (SELECT 1 FROM ec.member_trade_gates) AS fixture_verified
\gset
\if :fixture_verified
\else
SELECT 1 / 0;
\endif

DO $gate_constraints$
DECLARE
    fixture_member UUID := '018f0000-0000-7000-8000-000000000011';
    fixture_closure UUID := '018f0000-0000-7000-8000-000000000012';
BEGIN
    INSERT INTO ec.member_trade_gates (member_id, state, active_closure_id, version)
    VALUES (fixture_member, 'ACTIVE', NULL, 0);
    INSERT INTO ec.member_trade_gates (member_id, state, active_closure_id, version)
    VALUES ('018f0000-0000-7000-8000-000000000013', 'PREPARED', fixture_closure, 9007199254740991),
        ('018f0000-0000-7000-8000-000000000014', 'CLOSED', '018f0000-0000-7000-8000-000000000015', 1);

    IF NOT EXISTS (SELECT 1 FROM ec.member_trade_gates WHERE member_id = fixture_member
            AND state = 'ACTIVE' AND active_closure_id IS NULL AND version = 0)
        OR NOT EXISTS (SELECT 1 FROM ec.member_trade_gates
            WHERE member_id = '018f0000-0000-7000-8000-000000000013'
                AND state = 'PREPARED' AND active_closure_id = fixture_closure AND version = 9007199254740991) THEN
        RAISE EXCEPTION 'Member trade gate round trip failed';
    END IF;

    BEGIN
        INSERT INTO ec.member_trade_gates (member_id, state, active_closure_id, version)
        VALUES (fixture_member, 'ACTIVE', NULL, 0);
        RAISE EXCEPTION 'Duplicate member trade gate accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ec.member_trade_gates (member_id, state, active_closure_id, version)
        VALUES (NULL, 'ACTIVE', NULL, 0);
        RAISE EXCEPTION 'Missing member trade gate member accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.member_trade_gates SET state = 'UNKNOWN' WHERE member_id = fixture_member;
        RAISE EXCEPTION 'Unknown member trade gate state accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.member_trade_gates SET state = NULL WHERE member_id = fixture_member;
        RAISE EXCEPTION 'Missing member trade gate state accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.member_trade_gates SET version = -1 WHERE member_id = fixture_member;
        RAISE EXCEPTION 'Negative member trade gate version accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.member_trade_gates SET version = 9007199254740992 WHERE member_id = fixture_member;
        RAISE EXCEPTION 'Over-limit member trade gate version accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.member_trade_gates SET version = NULL WHERE member_id = fixture_member;
        RAISE EXCEPTION 'Missing member trade gate version accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
END;
$gate_constraints$;

ROLLBACK;
