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
    AND NOT EXISTS (SELECT 1 FROM ec.cart_claims) AS fixture_verified
\gset
\if :fixture_verified
\else
SELECT 1 / 0;
\endif

DO $cart_constraints$
DECLARE
    fixture_cart UUID := '018f0000-0000-7000-8000-000000000001';
    fixture_sku UUID := '018f0000-0000-7000-8000-000000000002';
    fixture_claim UUID := '018f0000-0000-7000-8000-000000000003';
    fixture_member UUID := '018f0000-0000-7000-8000-000000000004';
    fixture_time TIMESTAMPTZ := TIMESTAMPTZ '2027-01-01T00:00:00.123456Z';
BEGIN
    INSERT INTO ec.carts (id, owner_member_id, capability_hash, capability_key_version, version, created_at, updated_at, state)
    VALUES (fixture_cart, fixture_member, NULL, NULL, 9007199254740991, fixture_time, fixture_time, 'CLAIMED');
    INSERT INTO ec.cart_items (cart_id, sku_id, quantity, line_version)
    VALUES (fixture_cart, fixture_sku, 9007199254740991, 9007199254740991);
    INSERT INTO ec.cart_claims (claim_id, cart_id, member_id, claimed_at)
    VALUES (fixture_claim, fixture_cart, fixture_member, fixture_time);
    IF NOT EXISTS (SELECT 1 FROM ec.cart_items WHERE cart_id = fixture_cart AND sku_id = fixture_sku
        AND quantity = 9007199254740991 AND line_version = 9007199254740991)
        OR NOT EXISTS (SELECT 1 FROM ec.cart_claims WHERE claim_id = fixture_claim AND claimed_at = fixture_time) THEN
        RAISE EXCEPTION 'Cart boundary round trip failed';
    END IF;

    BEGIN
        INSERT INTO ec.carts (id, version, created_at, updated_at, state)
        VALUES (fixture_cart, 0, fixture_time, fixture_time, 'ACTIVE');
        RAISE EXCEPTION 'Duplicate cart accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.carts SET state = 'UNKNOWN' WHERE id = fixture_cart;
        RAISE EXCEPTION 'Unknown cart state accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.carts SET owner_member_id = NULL WHERE id = fixture_cart;
        RAISE EXCEPTION 'Claimed cart without owner accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.carts SET capability_hash = REPEAT('A', 64), capability_key_version = 'fixture' WHERE id = fixture_cart;
        RAISE EXCEPTION 'Invalid capability digest accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.carts SET capability_hash = REPEAT('a', 64) WHERE id = fixture_cart;
        RAISE EXCEPTION 'Capability digest without key version accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.carts SET capability_hash = REPEAT('a', 64), capability_key_version = REPEAT('v', 33) WHERE id = fixture_cart;
        RAISE EXCEPTION 'Overlong key version accepted';
    EXCEPTION WHEN string_data_right_truncation THEN NULL;
    END;
    BEGIN
        UPDATE ec.carts SET version = -1 WHERE id = fixture_cart;
        RAISE EXCEPTION 'Negative cart version accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.carts SET version = 9007199254740992 WHERE id = fixture_cart;
        RAISE EXCEPTION 'Cart version above maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ec.cart_items (cart_id, sku_id, quantity, line_version)
        VALUES (fixture_cart, fixture_sku, 1, 0);
        RAISE EXCEPTION 'Duplicate SKU accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ec.cart_items (cart_id, sku_id, quantity, line_version)
        VALUES ('018f0000-0000-7000-8000-000000000099', fixture_sku, 1, 0);
        RAISE EXCEPTION 'Cart item without cart accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.cart_items SET quantity = 0 WHERE cart_id = fixture_cart AND sku_id = fixture_sku;
        RAISE EXCEPTION 'Zero cart quantity accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.cart_items SET quantity = 9007199254740992 WHERE cart_id = fixture_cart AND sku_id = fixture_sku;
        RAISE EXCEPTION 'Cart quantity above maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.cart_items SET line_version = -1 WHERE cart_id = fixture_cart AND sku_id = fixture_sku;
        RAISE EXCEPTION 'Negative cart line version accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.cart_items SET line_version = 9007199254740992 WHERE cart_id = fixture_cart AND sku_id = fixture_sku;
        RAISE EXCEPTION 'Cart line version above maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ec.cart_claims (claim_id, cart_id, member_id, claimed_at)
        VALUES ('018f0000-0000-7000-8000-000000000005', fixture_cart, fixture_member, fixture_time);
        RAISE EXCEPTION 'Duplicate claim for cart accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ec.cart_claims (claim_id, cart_id, member_id, claimed_at)
        VALUES ('018f0000-0000-7000-8000-000000000006', '018f0000-0000-7000-8000-000000000099', fixture_member, fixture_time);
        RAISE EXCEPTION 'Claim without cart accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;

    INSERT INTO ec.carts (id, owner_member_id, capability_hash, capability_key_version, version, created_at, updated_at, state)
    VALUES ('018f0000-0000-7000-8000-000000000007', NULL, REPEAT('a', 64), REPEAT('v', 32), 0,
            fixture_time, fixture_time, 'ACTIVE');
END;
$cart_constraints$;

ROLLBACK;
