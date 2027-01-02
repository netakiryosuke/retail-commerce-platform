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

DO $reservation_constraints$
DECLARE
    sku UUID := '018f0000-0000-7000-8000-000000000011';
    reservation UUID := '018f0000-0000-7000-8000-000000000012';
    checkout UUID := '018f0000-0000-7000-8000-000000000013';
    other_reservation UUID := '018f0000-0000-7000-8000-000000000014';
    other_checkout UUID := '018f0000-0000-7000-8000-000000000015';
    order_identifier UUID := '018f0000-0000-7000-8000-000000000016';
    unknown_identifier UUID := '018f0000-0000-7000-8000-000000000099';
    created_at_value TIMESTAMPTZ := TIMESTAMPTZ '2027-01-01T00:00:00.123456Z';
BEGIN
    INSERT INTO inventory.inventory_balances (sku_id, on_hand, version, updated_at)
    VALUES (sku, 9007199254740991, 0, created_at_value);
    INSERT INTO inventory.inventory_reservations
        (id, checkout_id, order_id, state, created_at, expires_at, version, release_reason)
    VALUES (reservation, checkout, NULL, 'HELD', created_at_value,
            created_at_value + INTERVAL '20 minutes', 0, NULL);
    INSERT INTO inventory.inventory_reservation_lines (reservation_id, sku_id, quantity)
    VALUES (reservation, sku, 9007199254740991);
    INSERT INTO inventory.inventory_reservations
        (id, checkout_id, order_id, state, created_at, expires_at, version, release_reason)
    VALUES (other_reservation, other_checkout, NULL, 'EXPIRED', created_at_value, created_at_value,
            9007199254740991, NULL);
    IF NOT EXISTS (SELECT 1 FROM inventory.inventory_reservations WHERE id = reservation
        AND checkout_id = checkout AND order_id IS NULL AND state = 'HELD'
        AND created_at = created_at_value AND expires_at = created_at_value + INTERVAL '20 minutes'
        AND version = 0 AND release_reason IS NULL)
        OR NOT EXISTS (SELECT 1 FROM inventory.inventory_reservation_lines WHERE reservation_id = reservation
            AND sku_id = sku AND quantity = 9007199254740991) THEN
        RAISE EXCEPTION 'Inventory reservation round trip failed';
    END IF;

    BEGIN
        UPDATE inventory.inventory_reservations SET checkout_id = checkout WHERE id = other_reservation;
        RAISE EXCEPTION 'Duplicate checkout accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET id = reservation WHERE id = other_reservation;
        RAISE EXCEPTION 'Duplicate reservation accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET expires_at = created_at_value - INTERVAL '1 microsecond'
        WHERE id = reservation;
        RAISE EXCEPTION 'Expiry before creation accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET expires_at = created_at_value + INTERVAL '20 minutes 1 microsecond'
        WHERE id = reservation;
        RAISE EXCEPTION 'Expiry beyond maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET version = -1 WHERE id = reservation;
        RAISE EXCEPTION 'Negative version accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET version = 9007199254740992 WHERE id = reservation;
        RAISE EXCEPTION 'Version beyond maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET version = NULL WHERE id = reservation;
        RAISE EXCEPTION 'Missing version accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET state = 'UNKNOWN' WHERE id = reservation;
        RAISE EXCEPTION 'Unknown reservation state accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET order_id = order_identifier WHERE id = reservation;
        RAISE EXCEPTION 'Held reservation with order accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET order_id = order_identifier WHERE id = other_reservation;
        RAISE EXCEPTION 'Expired reservation with order accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET state = 'COMMITTED' WHERE id = reservation;
        RAISE EXCEPTION 'Committed reservation without order accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET state = 'SHIPPED' WHERE id = reservation;
        RAISE EXCEPTION 'Shipped reservation without order accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET state = 'RELEASED' WHERE id = reservation;
        RAISE EXCEPTION 'Released reservation without reason accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET release_reason = 'PRE_ORDER_COMPENSATION' WHERE id = reservation;
        RAISE EXCEPTION 'Unreleased reservation with reason accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET state = 'RELEASED', release_reason = 'UNKNOWN' WHERE id = reservation;
        RAISE EXCEPTION 'Unknown release reason accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservations SET state = 'RELEASED', release_reason = 'ORDER_CANCELLED'
        WHERE id = reservation;
        RAISE EXCEPTION 'Order cancellation without order accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_reservation_lines (reservation_id, sku_id, quantity)
        VALUES (reservation, sku, 1);
        RAISE EXCEPTION 'Duplicate reservation SKU accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservation_lines SET quantity = 0 WHERE reservation_id = reservation;
        RAISE EXCEPTION 'Zero reservation quantity accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservation_lines SET quantity = -1 WHERE reservation_id = reservation;
        RAISE EXCEPTION 'Negative reservation quantity accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservation_lines SET quantity = 9007199254740992 WHERE reservation_id = reservation;
        RAISE EXCEPTION 'Reservation quantity beyond maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservation_lines SET sku_id = unknown_identifier WHERE reservation_id = reservation;
        RAISE EXCEPTION 'Unknown SKU reservation accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_reservation_lines (reservation_id, sku_id, quantity)
        VALUES (unknown_identifier, sku, 1);
        RAISE EXCEPTION 'Unknown reservation accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;

    -- 保存形の制約だけを確認し、業務の遷移または採番・初期版は決定しない。
    UPDATE inventory.inventory_reservations SET state = 'COMMITTED', order_id = order_identifier
    WHERE id = reservation;
    BEGIN
        UPDATE inventory.inventory_reservations SET state = 'COMMITTED', order_id = order_identifier
        WHERE id = other_reservation;
        RAISE EXCEPTION 'Duplicate order accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    UPDATE inventory.inventory_reservations SET state = 'SHIPPED' WHERE id = reservation;
    UPDATE inventory.inventory_reservations SET state = 'RELEASED', release_reason = 'ORDER_CANCELLED'
    WHERE id = reservation;
    UPDATE inventory.inventory_reservations SET state = 'RELEASED', release_reason = 'PRE_ORDER_COMPENSATION'
    WHERE id = other_reservation;
END;
$reservation_constraints$;

ROLLBACK;
