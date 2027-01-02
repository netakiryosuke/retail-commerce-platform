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
INSERT INTO point.point_accounts
    (member_id, balance, available_principal, realized_debt, reserved, state, version, current_epoch)
VALUES
    ('00000000-0000-0000-0000-000000000020', -10, 0, 10, 0, 'ACTIVE', 1, NULL),
    ('00000000-0000-0000-0000-000000000021', 3, 3, 0, 0, 'ACTIVE', 5, 2);
INSERT INTO point.point_validity_periods (member_id, epoch, last_earned_on, valid_through, closed_at)
VALUES
    ('00000000-0000-0000-0000-000000000021', 1, DATE '2027-01-01', DATE '2028-01-01', '2028-01-01 15:00:00+00'),
    ('00000000-0000-0000-0000-000000000021', 2, DATE '2028-01-02', DATE '2029-01-02', NULL);
INSERT INTO point.point_operations
    (operation_key, member_id, account_member_id, account_version_before, account_version_after,
     kind, business_key, order_id, order_sequence, input_hash, result_ref, completed_at)
VALUES
    ('unearned-revoke', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000020',
     0, 1, 'ReturnRefunded', 'unearned-refund', '00000000-0000-0000-0000-000000000022', 2, repeat('e', 64), 'unearned-revoke', '2027-01-01 00:00:05+00'),
    ('old-epoch-earn', '00000000-0000-0000-0000-000000000021', '00000000-0000-0000-0000-000000000021',
     0, 1, 'OrderShipped', 'old-epoch-shipment', '00000000-0000-0000-0000-000000000023', 1, repeat('f', 64), 'old-epoch-earn', '2027-01-01 00:00:05+00'),
    ('closed-epoch-revoke', '00000000-0000-0000-0000-000000000021', '00000000-0000-0000-0000-000000000021',
     1, 3, 'ReturnRefunded', 'closed-epoch-refund', '00000000-0000-0000-0000-000000000023', 2, repeat('a', 64), 'closed-epoch-revoke', '2028-01-01 15:00:05+00'),
    ('new-epoch-earn', '00000000-0000-0000-0000-000000000021', '00000000-0000-0000-0000-000000000021',
     3, 4, 'OrderShipped', 'new-epoch-shipment', '00000000-0000-0000-0000-000000000024', 1, repeat('b', 64), 'new-epoch-earn', '2028-01-01 15:01:05+00'),
    ('new-epoch-revoke', '00000000-0000-0000-0000-000000000021', '00000000-0000-0000-0000-000000000021',
     4, 5, 'ReturnRefunded', 'new-epoch-refund', '00000000-0000-0000-0000-000000000024', 2, repeat('c', 64), 'new-epoch-revoke', '2029-01-02 15:00:04.999999+00');
INSERT INTO point.point_transactions
    (id, member_id, operation_key, sequence, kind, balance_delta, reserved_delta, available_principal_delta,
     realized_debt_delta, resulting_balance, resulting_reserved, epoch, occurred_at, actor_ref, reason)
VALUES
    ('00000000-0000-0000-0000-000000000025', '00000000-0000-0000-0000-000000000020', 'unearned-revoke',
     1, 'REVOKE', -10, 0, 0, 10, -10, 0, NULL, '2027-01-01 00:00:00+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000026', '00000000-0000-0000-0000-000000000021', 'old-epoch-earn',
     1, 'EARN', 20, 0, 20, 0, 20, 0, 1, '2027-01-01 00:00:00+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000027', '00000000-0000-0000-0000-000000000021', 'closed-epoch-revoke',
     1, 'EXPIRE', -20, 0, -20, 0, 0, 0, 1, '2028-01-01 15:00:00+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000028', '00000000-0000-0000-0000-000000000021', 'closed-epoch-revoke',
     2, 'REVOKE', -5, 0, 0, 5, -5, 0, 1, '2028-01-01 15:00:00+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000029', '00000000-0000-0000-0000-000000000021', 'new-epoch-earn',
     1, 'EARN', 10, 0, 5, -5, 5, 0, 2, '2028-01-01 15:01:00+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000021', 'new-epoch-revoke',
     1, 'REVOKE', -2, 0, -2, 0, 3, 0, 2, '2029-01-02 14:59:59.999999+00', 'fixture', 'fixture');
INSERT INTO point.point_accounts
    (member_id, balance, available_principal, realized_debt, reserved, state, version, current_epoch)
VALUES ('00000000-0000-0000-0000-000000000040', 26, 26, 0, 0, 'ACTIVE', 4, 1);
INSERT INTO point.point_validity_periods (member_id, epoch, last_earned_on, valid_through)
VALUES ('00000000-0000-0000-0000-000000000040', 1, DATE '2029-02-28', DATE '2030-02-28');
INSERT INTO point.point_operations
    (operation_key, member_id, account_member_id, account_version_before, account_version_after,
     kind, business_key, order_id, order_sequence, input_hash, result_ref, completed_at)
VALUES
    ('leap-earn', '00000000-0000-0000-0000-000000000040', '00000000-0000-0000-0000-000000000040',
     0, 1, 'OrderShipped', 'leap-shipment', '00000000-0000-0000-0000-000000000041', 1, repeat('d', 64), 'leap-earn', '2028-02-29 00:00:05+00'),
    ('leap-extension', '00000000-0000-0000-0000-000000000040', '00000000-0000-0000-0000-000000000040',
     1, 2, 'OrderShipped', 'leap-extension-shipment', '00000000-0000-0000-0000-000000000042', 1, repeat('e', 64), 'leap-extension', '2029-02-28 15:00:04.999999+00'),
    ('leap-same-day-extension', '00000000-0000-0000-0000-000000000040', '00000000-0000-0000-0000-000000000040',
     2, 3, 'OrderShipped', 'leap-same-day-shipment', '00000000-0000-0000-0000-000000000043', 1, repeat('f', 64), 'leap-same-day-extension', '2029-02-28 14:00:05+00'),
    ('leap-extended-revoke', '00000000-0000-0000-0000-000000000040', '00000000-0000-0000-0000-000000000040',
     3, 4, 'ReturnRefunded', 'leap-extended-refund', '00000000-0000-0000-0000-000000000043', 2, repeat('a', 64), 'leap-extended-revoke', '2029-03-01 00:00:05+00');
INSERT INTO point.point_transactions
    (id, member_id, operation_key, sequence, kind, balance_delta, reserved_delta, available_principal_delta,
     realized_debt_delta, resulting_balance, resulting_reserved, epoch, occurred_at, actor_ref, reason)
VALUES
    ('00000000-0000-0000-0000-000000000044', '00000000-0000-0000-0000-000000000040', 'leap-earn',
     1, 'EARN', 10, 0, 10, 0, 10, 0, 1, '2028-02-29 00:00:00+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000045', '00000000-0000-0000-0000-000000000040', 'leap-extension',
     1, 'EARN', 10, 0, 10, 0, 20, 0, 1, '2029-02-28 14:59:59.999999+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000046', '00000000-0000-0000-0000-000000000040', 'leap-same-day-extension',
     1, 'EARN', 10, 0, 10, 0, 30, 0, 1, '2029-02-28 14:00:00+00', 'fixture', 'fixture'),
    ('00000000-0000-0000-0000-000000000047', '00000000-0000-0000-0000-000000000040', 'leap-extended-revoke',
     1, 'REVOKE', -4, 0, -4, 0, 26, 0, 1, '2029-03-01 00:00:00+00', 'fixture', 'fixture');
SET CONSTRAINTS ALL IMMEDIATE;
CREATE TEMP TABLE point_v5_before ON COMMIT DROP AS
SELECT 'accounts' AS source, to_jsonb(point_accounts) AS value FROM point.point_accounts
UNION ALL SELECT 'periods', to_jsonb(point_validity_periods) FROM point.point_validity_periods
UNION ALL SELECT 'operations', to_jsonb(point_operations) FROM point.point_operations
UNION ALL SELECT 'transactions', to_jsonb(point_transactions) FROM point.point_transactions
UNION ALL SELECT 'reservations', to_jsonb(point_reservations) FROM point.point_reservations
UNION ALL SELECT 'principal_changes', to_jsonb(point_reservation_principal_changes) FROM point.point_reservation_principal_changes
UNION ALL SELECT 'earn_rules', to_jsonb(earn_rules) FROM point.earn_rules;
