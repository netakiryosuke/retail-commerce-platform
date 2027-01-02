INSERT INTO point.point_accounts
    (member_id, balance, available_principal, realized_debt, reserved, state, version, current_epoch)
VALUES ('00000000-0000-0000-0000-000000000001', 70, 0, 0, 80, 'ACTIVE', 3, 1);
INSERT INTO point.point_validity_periods (member_id, epoch, last_earned_on, valid_through)
VALUES ('00000000-0000-0000-0000-000000000001', 1, DATE '2027-01-01', DATE '2028-01-01');
INSERT INTO point.point_operations
    (operation_key, member_id, account_member_id, account_version_before, account_version_after,
     kind, business_key, order_id, order_sequence, input_hash, result_ref, completed_at)
VALUES
    ('earn', '00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001',
     0, 1, 'OrderShipped', 'shipment', '00000000-0000-0000-0000-000000000002', 1, repeat('a', 64), 'earn', '2027-01-01 00:00:05+00'),
    ('reserve', '00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001',
     1, 2, 'reserve', NULL, NULL, NULL, repeat('b', 64), 'reserve', '2027-01-01 00:01:05+00'),
    ('revoke', '00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001',
     2, 3, 'ReturnRefunded', 'refund', '00000000-0000-0000-0000-000000000002', 2, repeat('c', 64), 'revoke', '2027-01-01 00:02:05+00'),
    ('zero-order', '00000000-0000-0000-0000-000000000003', NULL, NULL, NULL,
     'OrderAccepted', 'zero-order', '00000000-0000-0000-0000-000000000004', 1, repeat('d', 64), 'zero-order', '2027-01-01 00:03:05+00');
INSERT INTO point.point_reservations
    (id, member_id, reservation_key, checkout_id, attempt_id, order_id, amount, protected_principal, reserved_at, epoch, state, version)
VALUES ('00000000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-000000000001',
    'reservation-key', '00000000-0000-0000-0000-000000000006', '00000000-0000-0000-0000-000000000007',
    NULL, 80, 70, '2027-01-01 00:01:00+00', 1, 'HELD', 1);
INSERT INTO point.point_transactions
    (id, member_id, operation_key, sequence, kind, balance_delta, reserved_delta, available_principal_delta,
     realized_debt_delta, resulting_balance, resulting_reserved, epoch, occurred_at, actor_ref, reason)
VALUES
    ('00000000-0000-0000-0000-000000000008', '00000000-0000-0000-0000-000000000001', 'earn',
     1, 'EARN', 100, 0, 100, 0, 100, 0, 1, '2027-01-01 00:00:00+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000009', '00000000-0000-0000-0000-000000000001', 'reserve',
     1, 'RESERVE', 0, 80, -80, 0, 100, 80, 1, '2027-01-01 00:01:00+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', 'revoke',
     1, 'REVOKE', -30, 0, -20, 0, 70, 80, 1, '2027-01-01 00:02:00+00', 'fixture', 'fixture');
INSERT INTO point.point_reservation_principal_changes
    (transaction_id, reservation_id, principal_delta, resulting_principal)
VALUES
    ('00000000-0000-0000-0000-000000000009', '00000000-0000-0000-0000-000000000005', 80, 80),
    ('00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000005', -10, 70);
INSERT INTO point.earn_rules (id, version_code, revision, unit_yen, points, effective_from, actor_ref, reason)
VALUES ('00000000-0000-0000-0000-000000000011', 'old-rule', 0, 100, 1, '2027-01-01 00:00:00+00', 'fixture', 'fixture');
SET CONSTRAINTS ALL IMMEDIATE;
CREATE TEMP TABLE point_v5_before ON COMMIT DROP AS
SELECT 'accounts' AS source, to_jsonb(point_accounts) AS value FROM point.point_accounts
UNION ALL SELECT 'periods', to_jsonb(point_validity_periods) FROM point.point_validity_periods
UNION ALL SELECT 'operations', to_jsonb(point_operations) FROM point.point_operations
UNION ALL SELECT 'transactions', to_jsonb(point_transactions) FROM point.point_transactions
UNION ALL SELECT 'reservations', to_jsonb(point_reservations) FROM point.point_reservations
UNION ALL SELECT 'principal_changes', to_jsonb(point_reservation_principal_changes) FROM point.point_reservation_principal_changes
UNION ALL SELECT 'earn_rules', to_jsonb(earn_rules) FROM point.earn_rules;
