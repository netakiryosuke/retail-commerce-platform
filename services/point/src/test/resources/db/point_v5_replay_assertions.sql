SET CONSTRAINTS ALL DEFERRED;
CREATE TEMP TABLE point_v5_after ON COMMIT DROP AS
SELECT 'accounts' AS source, to_jsonb(point_accounts) AS value FROM point.point_accounts
UNION ALL SELECT 'periods', to_jsonb(point_validity_periods) FROM point.point_validity_periods
UNION ALL SELECT 'operations', to_jsonb(point_operations)
    - ARRAY['operation_occurred_at','target_reservation_id','release_mode','target_order_id','adjustment_kind'] FROM point.point_operations
UNION ALL SELECT 'transactions', to_jsonb(point_transactions) FROM point.point_transactions
UNION ALL SELECT 'reservations', to_jsonb(point_reservations) FROM point.point_reservations
UNION ALL SELECT 'principal_changes', to_jsonb(point_reservation_principal_changes) FROM point.point_reservation_principal_changes
UNION ALL SELECT 'earn_rules', to_jsonb(earn_rules) FROM point.earn_rules;
DO $migration_checks$
BEGIN
    IF EXISTS ((SELECT * FROM point_v5_before EXCEPT ALL SELECT * FROM point_v5_after)
        UNION ALL (SELECT * FROM point_v5_after EXCEPT ALL SELECT * FROM point_v5_before))
        OR (SELECT COUNT(*) FROM point.point_operations WHERE account_version_after IS NOT NULL
            AND operation_occurred_at = completed_at - INTERVAL '5 seconds') <> 23
        OR NOT EXISTS (SELECT 1 FROM point.point_operations WHERE operation_key = 'reserve'
            AND target_reservation_id = '00000000-0000-0000-0000-000000000005' AND target_order_id IS NULL
            AND release_mode IS NULL AND adjustment_kind IS NULL)
        OR NOT EXISTS (SELECT 1 FROM point.point_operations WHERE operation_key = 'zero-order'
            AND account_member_id IS NULL AND account_version_after IS NULL AND operation_occurred_at IS NULL
            AND target_reservation_id IS NULL)
        OR NOT EXISTS (SELECT 1 FROM point.point_transactions WHERE operation_key = 'unearned-revoke' AND epoch IS NULL)
        OR NOT EXISTS (SELECT 1 FROM point.point_transactions WHERE operation_key = 'closed-epoch-revoke' AND kind = 'REVOKE' AND epoch = 1)
        OR NOT EXISTS (SELECT 1 FROM point.point_transactions WHERE operation_key = 'new-epoch-revoke' AND epoch = 2)
        OR NOT EXISTS (SELECT 1 FROM point.point_validity_periods WHERE member_id = '00000000-0000-0000-0000-000000000040'
            AND epoch = 1 AND last_earned_on = DATE '2029-02-28' AND valid_through = DATE '2030-02-28' AND closed_at IS NULL)
        OR (SELECT COUNT(*) FROM point.point_transactions) <> 25
        OR (SELECT COUNT(*) FROM point.point_reservation_principal_changes) <> 11
        OR NOT EXISTS (SELECT 1 FROM point.point_accounts WHERE balance = 70 AND reserved = 80 AND version = 3)
        OR NOT EXISTS (SELECT 1 FROM point.point_reservations WHERE protected_principal = 70 AND version = 1)
        OR NOT EXISTS (SELECT 1 FROM point.point_reservations WHERE id = '00000000-0000-7000-8000-000000000052' AND protected_principal = 40 AND version = 0)
        OR NOT EXISTS (SELECT 1 FROM point.point_reservations WHERE id = '00000000-0000-7000-8000-000000000053' AND protected_principal = 30 AND version = 1)
        OR NOT EXISTS (SELECT 1 FROM point.point_accounts WHERE member_id = '00000000-0000-0000-0000-000000000051' AND balance = -6 AND realized_debt = 6 AND reserved = 80)
        OR NOT EXISTS (SELECT 1 FROM point.point_reservation_principal_changes WHERE transaction_id = '00000000-0000-7000-8000-000000000127' AND reservation_id = '00000000-0000-7000-8000-000000000054' AND resulting_principal = 10)
        OR NOT EXISTS (SELECT 1 FROM point.earn_rules WHERE version_code = 'old-rule' AND unit_yen = 100 AND points = 1)
    THEN RAISE EXCEPTION 'Point V4 to V5 preservation failed';
    END IF;
    BEGIN
        UPDATE point.point_operations SET completed_at = operation_occurred_at - INTERVAL '1 second' WHERE operation_key = 'earn';
        RAISE EXCEPTION 'Missing time-order constraint';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE point.point_operations SET operation_occurred_at = NULL WHERE operation_key = 'earn';
        RAISE EXCEPTION 'Missing required operation time constraint';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE point.point_operations SET target_reservation_id = NULL WHERE operation_key = 'reserve';
        RAISE EXCEPTION 'Missing required reserve target constraint';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE point.point_operations SET target_reservation_id = '00000000-0000-0000-0000-000000000005'
        WHERE operation_key = 'revoke';
        RAISE EXCEPTION 'Unexpected target allowed';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE point.point_operations SET kind = 'adjust', target_reservation_id = NULL WHERE operation_key = 'reserve';
        RAISE EXCEPTION 'Missing adjustment provenance constraint';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE point.point_operations SET adjustment_kind = 'NEW_EARN' WHERE operation_key = 'earn';
        RAISE EXCEPTION 'Unexpected adjustment provenance allowed';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE point.point_operations SET kind = 'release', release_mode = 'ORDER_CANCELLED' WHERE operation_key = 'reserve';
        RAISE EXCEPTION 'Missing order cancellation target constraint';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    INSERT INTO point.point_accounts
        (member_id, balance, available_principal, realized_debt, reserved, state, version, current_epoch)
    VALUES ('00000000-0000-0000-0000-000000000003', 0, 0, 0, 0, 'ACTIVE', 0, 1);
    INSERT INTO point.point_validity_periods (member_id, epoch, last_earned_on, valid_through)
    VALUES ('00000000-0000-0000-0000-000000000003', 1, DATE '2027-01-01', DATE '2028-01-01');
    INSERT INTO point.point_reservations
        (id, member_id, reservation_key, checkout_id, attempt_id, amount, protected_principal, reserved_at, epoch, state, version)
    VALUES ('00000000-0000-0000-0000-000000000099', '00000000-0000-0000-0000-000000000003',
        'other-reservation', '00000000-0000-0000-0000-000000000098', '00000000-0000-0000-0000-000000000097',
        1, 0, '2027-01-01 00:01:00+00', 1, 'RELEASED', 1);
    BEGIN
        UPDATE point.point_operations SET target_reservation_id = '00000000-0000-0000-0000-000000000099'
        WHERE operation_key = 'reserve';
        SET CONSTRAINTS point.point_operations_target_reservation_fk IMMEDIATE;
        RAISE EXCEPTION 'Missing target reservation foreign key';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
END;
$migration_checks$;
