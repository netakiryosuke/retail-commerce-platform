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

DO $order_constraints$
DECLARE
    fixture_cart_id UUID := '018f0000-0000-7000-8000-000000000101';
    fixture_member_id UUID := '018f0000-0000-7000-8000-000000000102';
    fixture_checkout_id UUID := '018f0000-0000-7000-8000-000000000103';
    fixture_attempt_id UUID := '018f0000-0000-7000-8000-000000000104';
    fixture_order_id UUID := '018f0000-0000-7000-8000-000000000105';
    quote_required_state VARCHAR(32);
BEGIN
    INSERT INTO ec.carts (id, owner_member_id, version, created_at, updated_at, state)
    VALUES (fixture_cart_id, fixture_member_id, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'CLAIMED');
    INSERT INTO ec.checkouts (id, cart_id, member_id, cart_version, state, requested_points, created_at, version)
    VALUES (fixture_checkout_id, fixture_cart_id, fixture_member_id, 0, 'REQUESTING', 0, CURRENT_TIMESTAMP, 0);
    INSERT INTO ec.checkout_lines (checkout_id, line_id, cart_id, sku_id, quantity, cart_line_version)
    VALUES (fixture_checkout_id, fixture_order_id, fixture_cart_id, fixture_attempt_id, 1, 0);
    BEGIN
        UPDATE ec.checkouts SET state = 'CANCELLED', delivery_snapshot = '{}'::jsonb WHERE id = fixture_checkout_id;
        RAISE EXCEPTION 'Terminal checkout retained delivery snapshot';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.checkout_lines SET sku_name = 'partial' WHERE ec.checkout_lines.checkout_id = fixture_checkout_id;
        RAISE EXCEPTION 'Partial quote line accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.checkouts SET gross_yen = 0 WHERE id = fixture_checkout_id;
        RAISE EXCEPTION 'Partial quote accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    FOREACH quote_required_state IN ARRAY ARRAY['OPEN', 'PROCESSING', 'FINALIZING', 'COMPLETED'] LOOP
        BEGIN
            UPDATE ec.checkouts SET state = quote_required_state, inventory_reservation_id = fixture_order_id,
                expires_at = CURRENT_TIMESTAMP WHERE id = fixture_checkout_id;
            RAISE EXCEPTION 'Checkout advanced without fixed quote';
        EXCEPTION WHEN check_violation THEN NULL;
        END;
    END LOOP;
    UPDATE ec.checkouts SET state = 'PROCESSING', inventory_reservation_id = fixture_order_id,
        expires_at = CURRENT_TIMESTAMP, quote_id = fixture_order_id, quote_version = 0,
        gross_yen = 0, tax_yen = 0, net_yen = 0, discount_yen = 0, shipping_yen = 0, charge_yen = 0
    WHERE id = fixture_checkout_id;
    UPDATE ec.checkout_lines SET common_category_id = fixture_member_id, category_name = 'fixture',
        sku_name = 'fixture', product_version = 0, price_version_id = fixture_order_id,
        tax_version_id = fixture_order_id, point_rule_version = 'fixture', unit_price_yen = 0,
        price_type = 'INCLUSIVE', quote_tax_rate_bps = 0, common_point_earn_allowed = FALSE,
        common_point_redeem_allowed = FALSE, ec_point_earn_allowed = FALSE, ec_point_redeem_allowed = FALSE,
        gross_yen = 0, discount_yen = 0, charge_yen = 0, tax_yen = 0, net_yen = 0, earned_points = 0
    WHERE ec.checkout_lines.checkout_id = fixture_checkout_id;
    INSERT INTO ec.payment_attempts (id, checkout_id, order_candidate_id, state, quote_id, quote_version,
        charge_yen, points, point_reservation_decision, external_operation_keys, version, created_at)
    VALUES (fixture_attempt_id, fixture_checkout_id, fixture_order_id, 'AUTHORIZE_PENDING', fixture_order_id, 0,
        0, 0, 'NOT_REQUIRED', '{}'::jsonb, 0, CURRENT_TIMESTAMP);
    BEGIN
        INSERT INTO ec.payment_attempts (id, checkout_id, order_candidate_id, state, quote_id, quote_version,
            charge_yen, points, point_reservation_decision, external_operation_keys, version, created_at)
        VALUES (fixture_order_id, fixture_checkout_id, fixture_attempt_id, 'UNKNOWN', fixture_order_id, 0,
            0, 0, 'NOT_REQUIRED', '{}'::jsonb, 0, CURRENT_TIMESTAMP);
        RAISE EXCEPTION 'Two active attempts accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    UPDATE ec.payment_attempts SET state = 'ACCEPTED' WHERE id = fixture_attempt_id;
    UPDATE ec.checkouts SET state = 'COMPLETED' WHERE id = fixture_checkout_id;
    INSERT INTO ec.ec_orders (id, order_number, checkout_id, attempt_id, member_id, state,
        agreed_gross_yen, agreed_charge_yen, agreed_discount_yen, agreed_shipping_yen, point_total,
        earned_rule_version, inventory_reservation_id, accepted_at, version)
    VALUES (fixture_order_id, 'fixture-order', fixture_checkout_id, fixture_attempt_id, fixture_member_id, 'ACCEPTED',
        0, 0, 0, 0, 0, 'fixture', fixture_order_id, CURRENT_TIMESTAMP, 0);
    BEGIN
        UPDATE ec.ec_orders SET agreed_charge_yen = 1 WHERE id = fixture_order_id;
        RAISE EXCEPTION 'Invalid order amount accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.ec_orders SET state = 'DELIVERED' WHERE id = fixture_order_id;
        RAISE EXCEPTION 'Delivery without completion time accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END;
$order_constraints$;
ROLLBACK;
