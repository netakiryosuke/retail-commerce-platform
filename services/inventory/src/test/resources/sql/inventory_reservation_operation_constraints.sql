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

DO $reservation_operation_constraints$
DECLARE
    reservation UUID := '018f0000-0000-7000-8000-000000000031';
    checkout UUID := '018f0000-0000-7000-8000-000000000032';
    extension UUID := '018f0000-0000-7000-8000-000000000033';
    attempt UUID := '018f0000-0000-7000-8000-000000000034';
    unknown_identifier UUID := '018f0000-0000-7000-8000-000000000099';
    created_at_value TIMESTAMPTZ := TIMESTAMPTZ '2027-01-01T00:00:00.123456Z';
    evaluated_time TIMESTAMPTZ := created_at_value + INTERVAL '10 minutes';
    effective_time TIMESTAMPTZ := evaluated_time + INTERVAL '5 minutes';
BEGIN
    INSERT INTO inventory.inventory_reservations
        (id, checkout_id, state, created_at, expires_at, version)
    VALUES (reservation, checkout, 'HELD', created_at_value, effective_time, 0);
    INSERT INTO inventory.inventory_reservation_extensions
        (id, reservation_id, attempt_id, effective_expires_at, evaluated_at, extended)
    VALUES (extension, reservation, attempt, effective_time, evaluated_time, FALSE);

    IF NOT EXISTS (SELECT 1 FROM inventory.inventory_reservation_extensions WHERE id = extension
        AND reservation_id = reservation AND attempt_id = attempt AND effective_expires_at = effective_time
        AND evaluated_at = evaluated_time AND NOT extended) THEN
        RAISE EXCEPTION 'Inventory extension round trip failed';
    END IF;
    BEGIN
        INSERT INTO inventory.inventory_reservation_extensions
        VALUES (unknown_identifier, reservation, attempt, effective_time, evaluated_time, TRUE);
        RAISE EXCEPTION 'Duplicate reservation attempt accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO inventory.inventory_reservation_extensions
        VALUES (unknown_identifier, unknown_identifier, attempt, effective_time, evaluated_time, FALSE);
        RAISE EXCEPTION 'Unknown reservation accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservation_extensions
        SET effective_expires_at = effective_time - INTERVAL '1 microsecond' WHERE id = extension;
        RAISE EXCEPTION 'Insufficient remaining payment hold accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservation_extensions SET attempt_id = NULL WHERE id = extension;
        RAISE EXCEPTION 'Missing extension attempt accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservation_extensions SET extended = NULL WHERE id = extension;
        RAISE EXCEPTION 'Missing extension outcome accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_reservation_extensions SET evaluated_at = NULL WHERE id = extension;
        RAISE EXCEPTION 'Missing evaluation time accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;

    INSERT INTO inventory.inventory_operations
        (client_scope, operation, key_hash, input_hash, result_ref, result_status, completed_at)
    VALUES ('fixture-client', 'fixture-operation', repeat('a', 64), repeat('b', 64),
            extension::VARCHAR, 'fixture-success', evaluated_time),
           ('other-client', 'fixture-operation', repeat('a', 64), repeat('b', 64),
            NULL, 'fixture-failure', evaluated_time),
           ('fixture-client', 'other-operation', repeat('a', 64), repeat('b', 64),
            NULL, 'fixture-failure', evaluated_time);

    IF NOT EXISTS (SELECT 1 FROM inventory.inventory_operations WHERE client_scope = 'fixture-client'
        AND operation = 'fixture-operation' AND key_hash = repeat('a', 64)
        AND input_hash = repeat('b', 64) AND result_ref = extension::VARCHAR
        AND result_status = 'fixture-success' AND completed_at = evaluated_time) THEN
        RAISE EXCEPTION 'Inventory operation round trip failed';
    END IF;
    BEGIN
        INSERT INTO inventory.inventory_operations VALUES
            ('fixture-client', 'fixture-operation', repeat('a', 64), repeat('c', 64),
                NULL, 'fixture-failure', evaluated_time);
        RAISE EXCEPTION 'Duplicate operation key accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_operations SET key_hash = repeat('A', 64);
        RAISE EXCEPTION 'Uppercase key hash accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_operations SET input_hash = repeat('b', 63);
        RAISE EXCEPTION 'Short input hash accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_operations SET input_hash = repeat('g', 64);
        RAISE EXCEPTION 'Nonhex input hash accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_operations SET client_scope = '';
        RAISE EXCEPTION 'Empty client scope accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_operations SET operation = repeat('x', 65);
        RAISE EXCEPTION 'Oversized operation accepted';
    EXCEPTION WHEN string_data_right_truncation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_operations SET result_ref = '';
        RAISE EXCEPTION 'Empty result reference accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_operations SET result_status = '';
        RAISE EXCEPTION 'Empty result status accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE inventory.inventory_operations SET completed_at = NULL;
        RAISE EXCEPTION 'Missing completion time accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
END;
$reservation_operation_constraints$;
ROLLBACK;
