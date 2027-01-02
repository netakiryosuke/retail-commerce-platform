\set ON_ERROR_STOP on
BEGIN;
-- このSQLはsmoke.shが所有を確認して目印を設定した新規DBだけで実行する。
SELECT current_database() = 'inventory' AND current_user = 'inventory_app'
    AND session_user = 'inventory_app' AND current_schema() = 'inventory'
    AND current_setting('application_name') = :'fixture_name'
    AND inet_server_addr() = CAST(:'fixture_address' AS inet) AND inet_server_port() = 5432
    AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user
        AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
    AND (SELECT COUNT(*) FROM public.flyway_schema_history) = 5
    AND (SELECT COUNT(*) FROM public.flyway_schema_history WHERE success AND installed_by = current_user
        AND ((version = '1' AND script = 'V1__create_service_schema.sql')
            OR (version = '2' AND script = 'V2__create_inventory_balance_tables.sql')
            OR (version = '3' AND script = 'V3__create_inventory_reservation_tables.sql')
            OR (version = '4' AND script = 'V4__create_inventory_shipment_tables.sql')
            OR (version = '5' AND script = 'V5__create_inventory_reservation_operation_tables.sql'))) = 5
    AND (SELECT COUNT(*) FROM inventory.inventory_ci_fixture_guard) = 1
    AND EXISTS (SELECT 1 FROM inventory.inventory_ci_fixture_guard WHERE marker = :'fixture_marker')
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_balances)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_adjustments)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_reservations)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_reservation_lines)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_shipments)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_shipment_lines)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_reservation_extensions)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_operations) AS fixture_verified
\gset
\if :fixture_verified
\else
SELECT 1 / 0;
\endif

DO $shipment_constraints$
DECLARE
    sku UUID := '018f0000-0000-7000-8000-000000000021';
    reservation UUID := '018f0000-0000-7000-8000-000000000022';
    checkout UUID := '018f0000-0000-7000-8000-000000000023';
    order_identifier UUID := '018f0000-0000-7000-8000-000000000024';
    shipment UUID := '018f0000-0000-7000-8000-000000000025';
    other_reservation UUID := '018f0000-0000-7000-8000-000000000026';
    other_checkout UUID := '018f0000-0000-7000-8000-000000000027';
    other_order UUID := '018f0000-0000-7000-8000-000000000028';
    other_shipment UUID := '018f0000-0000-7000-8000-000000000029';
    unknown_identifier UUID := '018f0000-0000-7000-8000-000000000099';
    created_at_value TIMESTAMPTZ := TIMESTAMPTZ '2027-01-01T00:00:00.123456Z';
    shipped_at_value TIMESTAMPTZ := created_at_value + INTERVAL '30 minutes';
BEGIN
    INSERT INTO inventory.inventory_balances (sku_id, on_hand, version, updated_at)
    VALUES (sku, 0, 7, shipped_at_value);
    INSERT INTO inventory.inventory_reservations
        (id, checkout_id, order_id, state, created_at, expires_at, version)
    VALUES (reservation, checkout, order_identifier, 'SHIPPED', created_at_value,
            created_at_value + INTERVAL '15 minutes', 7),
           (other_reservation, other_checkout, other_order, 'SHIPPED', created_at_value,
            created_at_value + INTERVAL '15 minutes', 7);
    INSERT INTO inventory.inventory_reservation_lines (reservation_id, sku_id, quantity)
    VALUES (reservation, sku, 9007199254740991), (other_reservation, sku, 1);
    INSERT INTO inventory.inventory_shipments (shipment_id, reservation_id, order_id, shipped_at)
    VALUES (shipment, reservation, order_identifier, shipped_at_value);
    INSERT INTO inventory.inventory_shipment_lines (shipment_id, sku_id, quantity)
    VALUES (shipment, sku, 9007199254740991);

    IF NOT EXISTS (SELECT 1 FROM inventory.inventory_shipments WHERE shipment_id = shipment
        AND reservation_id = reservation AND order_id = order_identifier AND shipped_at = shipped_at_value)
        OR NOT EXISTS (SELECT 1 FROM inventory.inventory_shipment_lines WHERE shipment_id = shipment
            AND sku_id = sku AND quantity = 9007199254740991) THEN
        RAISE EXCEPTION 'Inventory shipment round trip failed';
    END IF;

    BEGIN
        INSERT INTO inventory.inventory_shipments (shipment_id, reservation_id, order_id, shipped_at)
        VALUES (shipment, other_reservation, other_order, shipped_at_value);
        RAISE EXCEPTION 'Duplicate shipment accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_shipments (shipment_id, reservation_id, order_id, shipped_at)
        VALUES (other_shipment, reservation, other_order, shipped_at_value);
        RAISE EXCEPTION 'Duplicate shipment reservation accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_shipments (shipment_id, reservation_id, order_id, shipped_at)
        VALUES (other_shipment, other_reservation, order_identifier, shipped_at_value);
        RAISE EXCEPTION 'Duplicate shipment order accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_shipments (shipment_id, reservation_id, order_id, shipped_at)
        VALUES (other_shipment, unknown_identifier, other_order, shipped_at_value);
        RAISE EXCEPTION 'Unknown shipment reservation accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_shipments SET reservation_id = NULL WHERE shipment_id = shipment;
        RAISE EXCEPTION 'Missing shipment reservation accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_shipments SET order_id = NULL WHERE shipment_id = shipment;
        RAISE EXCEPTION 'Missing shipment order accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_shipments SET shipped_at = NULL WHERE shipment_id = shipment;
        RAISE EXCEPTION 'Missing shipment time accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_shipment_lines (shipment_id, sku_id, quantity)
        VALUES (shipment, sku, 1);
        RAISE EXCEPTION 'Duplicate shipment SKU accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_shipment_lines (shipment_id, sku_id, quantity)
        VALUES (unknown_identifier, sku, 1);
        RAISE EXCEPTION 'Unknown shipment accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_shipment_lines (shipment_id, sku_id, quantity)
        VALUES (shipment, unknown_identifier, 1);
        RAISE EXCEPTION 'Unknown shipment SKU accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_shipment_lines SET quantity = 0 WHERE shipment_id = shipment;
        RAISE EXCEPTION 'Zero shipment quantity accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_shipment_lines SET quantity = -1 WHERE shipment_id = shipment;
        RAISE EXCEPTION 'Negative shipment quantity accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_shipment_lines SET quantity = 9007199254740992 WHERE shipment_id = shipment;
        RAISE EXCEPTION 'Shipment quantity beyond maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_shipment_lines SET quantity = NULL WHERE shipment_id = shipment;
        RAISE EXCEPTION 'Missing shipment quantity accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;

    INSERT INTO inventory.inventory_shipments (shipment_id, reservation_id, order_id, shipped_at)
    VALUES (other_shipment, other_reservation, other_order, shipped_at_value);
    INSERT INTO inventory.inventory_shipment_lines (shipment_id, sku_id, quantity)
    VALUES (other_shipment, sku, 1);
END;
$shipment_constraints$;

ROLLBACK;
