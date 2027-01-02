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

DO $inventory_constraints$
DECLARE
    sku UUID := '018f0000-0000-7000-8000-000000000001';
    adjustment UUID := '018f0000-0000-7000-8000-000000000002';
    occurred_at_value TIMESTAMPTZ := TIMESTAMPTZ '2027-01-01T00:00:00.123456Z';
BEGIN
    INSERT INTO inventory.inventory_balances (sku_id, on_hand, version, updated_at)
    VALUES (sku, 0, 0, occurred_at_value);
    INSERT INTO inventory.inventory_adjustments
        (id, sku_id, delta, resulting_on_hand, kind, reason_code, actor_ref, occurred_at)
    VALUES (adjustment, sku, 9007199254740991, 9007199254740991, 'RECEIPT',
            REPEAT('𠮷', 128), REPEAT('𠮷', 128), occurred_at_value);
    UPDATE inventory.inventory_balances
    SET on_hand = 9007199254740991, version = 9007199254740991 WHERE sku_id = sku;
    IF NOT EXISTS (SELECT 1 FROM inventory.inventory_balances WHERE sku_id = sku
        AND on_hand = 9007199254740991 AND version = 9007199254740991 AND updated_at = occurred_at_value)
        OR NOT EXISTS (SELECT 1 FROM inventory.inventory_adjustments WHERE id = adjustment
            AND CHAR_LENGTH(reason_code) = 128 AND CHAR_LENGTH(actor_ref) = 128 AND occurred_at = occurred_at_value) THEN
        RAISE EXCEPTION 'Inventory boundary round trip failed';
    END IF;

    BEGIN
        INSERT INTO inventory.inventory_balances VALUES (sku, 0, 0, occurred_at_value);
        RAISE EXCEPTION 'Duplicate SKU accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_balances SET on_hand = -1 WHERE sku_id = sku;
        RAISE EXCEPTION 'Negative stock accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_balances SET on_hand = 9007199254740992 WHERE sku_id = sku;
        RAISE EXCEPTION 'Stock above maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_balances SET version = -1 WHERE sku_id = sku;
        RAISE EXCEPTION 'Negative version accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_balances SET version = 9007199254740992 WHERE sku_id = sku;
        RAISE EXCEPTION 'Version above maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET sku_id = '018f0000-0000-7000-8000-000000000099'
        WHERE id = adjustment;
        RAISE EXCEPTION 'Unknown SKU adjustment accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_adjustments
        SELECT id, sku_id, delta, resulting_on_hand, kind, reason_code, actor_ref, occurred_at
        FROM inventory.inventory_adjustments WHERE id = adjustment;
        RAISE EXCEPTION 'Duplicate adjustment accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET delta = 0 WHERE id = adjustment;
        RAISE EXCEPTION 'Zero adjustment accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET delta = 9007199254740992 WHERE id = adjustment;
        RAISE EXCEPTION 'Adjustment above maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET delta = -1, resulting_on_hand = 1 WHERE id = adjustment;
        RAISE EXCEPTION 'Negative receipt accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET kind = 'UNKNOWN' WHERE id = adjustment;
        RAISE EXCEPTION 'Unknown adjustment kind accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET resulting_on_hand = -1 WHERE id = adjustment;
        RAISE EXCEPTION 'Negative resulting stock accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET resulting_on_hand = 9007199254740992 WHERE id = adjustment;
        RAISE EXCEPTION 'Resulting stock above maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET delta = 1, resulting_on_hand = 0 WHERE id = adjustment;
        RAISE EXCEPTION 'Negative previous stock accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET kind = 'CORRECTION', delta = -1,
            resulting_on_hand = 9007199254740991 WHERE id = adjustment;
        RAISE EXCEPTION 'Previous stock above maximum accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET reason_code = '' WHERE id = adjustment;
        RAISE EXCEPTION 'Empty reason accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET actor_ref = '' WHERE id = adjustment;
        RAISE EXCEPTION 'Empty actor accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET reason_code = REPEAT('𠮷', 129) WHERE id = adjustment;
        RAISE EXCEPTION 'Too long reason accepted';
    EXCEPTION WHEN string_data_right_truncation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_adjustments SET actor_ref = REPEAT('𠮷', 129) WHERE id = adjustment;
        RAISE EXCEPTION 'Too long actor accepted';
    EXCEPTION WHEN string_data_right_truncation THEN NULL;
    END;

    -- CHECKは空白の正規化を要求しないため、コードポイントとして有効な値を維持する。
    INSERT INTO inventory.inventory_adjustments
        (id, sku_id, delta, resulting_on_hand, kind, reason_code, actor_ref, occurred_at)
    VALUES ('018f0000-0000-7000-8000-000000000003', sku, -9007199254740991, 0,
            'CORRECTION', ' ', ' ', occurred_at_value);
END;
$inventory_constraints$;

ROLLBACK;
