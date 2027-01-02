ALTER TABLE point.point_operations
    ADD COLUMN operation_occurred_at TIMESTAMPTZ,
    ADD COLUMN target_reservation_id UUID,
    ADD COLUMN release_mode VARCHAR(32),
    ADD COLUMN target_order_id UUID,
    ADD COLUMN adjustment_kind VARCHAR(16);

WITH ledger_summary AS (
    SELECT operation_key,
           COUNT(*) AS ledger_count,
           MIN(sequence) AS first_sequence,
           MAX(sequence) AS last_sequence,
           MIN(occurred_at) AS occurred_at,
           COUNT(DISTINCT occurred_at) AS time_count
    FROM point.point_transactions
    GROUP BY operation_key
)
UPDATE point.point_operations
SET operation_occurred_at = ledger_summary.occurred_at
FROM ledger_summary
INNER JOIN point.point_transactions AS action
    ON action.operation_key = ledger_summary.operation_key AND action.sequence = ledger_summary.last_sequence
LEFT JOIN point.point_transactions AS expiration
    ON expiration.operation_key = ledger_summary.operation_key AND expiration.sequence = 1
WHERE point_operations.operation_key = ledger_summary.operation_key
    AND point_operations.account_version_after IS NOT NULL
    AND ledger_summary.ledger_count IN (1, 2)
    AND ledger_summary.first_sequence = 1
    AND ledger_summary.last_sequence = ledger_summary.ledger_count
    AND ledger_summary.time_count = 1
    AND isfinite(ledger_summary.occurred_at)
    AND isfinite(point_operations.completed_at)
    AND ledger_summary.occurred_at <= point_operations.completed_at
    AND point_operations.account_version_after - point_operations.account_version_before = ledger_summary.ledger_count
    AND (ledger_summary.ledger_count = 1 OR (expiration.kind = 'EXPIRE'
        AND expiration.balance_delta <= 0 AND expiration.available_principal_delta = expiration.balance_delta
        AND expiration.realized_debt_delta = 0 AND expiration.reserved_delta = 0
        AND NOT EXISTS (SELECT 1 FROM point.point_reservation_principal_changes
            WHERE transaction_id = expiration.id)))
    AND ((point_operations.kind = 'OrderShipped' AND action.kind = 'EARN' AND action.balance_delta > 0
        AND action.reserved_delta = 0 AND action.available_principal_delta >= 0 AND action.realized_debt_delta <= 0
        AND NOT EXISTS (SELECT 1 FROM point.point_reservation_principal_changes WHERE transaction_id = action.id))
        OR (point_operations.kind = 'ReturnRefunded' AND action.kind = 'REVOKE' AND action.balance_delta < 0
        AND action.reserved_delta = 0 AND action.available_principal_delta <= 0 AND action.realized_debt_delta >= 0
        AND NOT EXISTS (SELECT 1 FROM point.point_reservation_principal_changes AS changes
            INNER JOIN point.point_reservations ON point_reservations.id = changes.reservation_id
            WHERE changes.transaction_id = action.id AND (changes.principal_delta >= 0
                OR point_reservations.member_id <> action.member_id)))
        OR (point_operations.kind = 'reserve' AND action.kind = 'RESERVE' AND action.reserved_delta > 0 AND action.balance_delta = 0
        AND action.available_principal_delta = -action.reserved_delta AND action.realized_debt_delta = 0));

UPDATE point.point_operations
SET target_reservation_id = point_reservations.id
FROM point.point_transactions
INNER JOIN point.point_reservation_principal_changes
    ON point_reservation_principal_changes.transaction_id = point_transactions.id
INNER JOIN point.point_reservations
    ON point_reservations.id = point_reservation_principal_changes.reservation_id
WHERE point_operations.operation_key = point_transactions.operation_key
    AND point_operations.kind = 'reserve'
    AND point_operations.operation_occurred_at = point_transactions.occurred_at
    AND point_transactions.kind = 'RESERVE'
    AND point_transactions.member_id = point_reservations.member_id
    AND point_transactions.epoch = point_reservations.epoch
    AND point_transactions.reserved_delta = point_reservations.amount
    AND point_reservations.reserved_at = point_transactions.occurred_at
    AND point_reservation_principal_changes.principal_delta = point_reservations.amount
    AND point_reservation_principal_changes.resulting_principal = point_reservations.amount
    AND (SELECT COUNT(*) FROM point.point_reservation_principal_changes AS changes
         WHERE changes.transaction_id = point_transactions.id) = 1;

DO $replay_migration$
BEGIN
    IF EXISTS (
        SELECT 1 FROM point.point_transactions
        INNER JOIN point.point_operations ON point_operations.operation_key = point_transactions.operation_key
        WHERE point_operations.account_version_after IS NULL
    ) OR EXISTS (
        SELECT 1 FROM (
            SELECT account_version_before, LAG(account_version_after, 1, 0::BIGINT) OVER (
                PARTITION BY account_member_id ORDER BY account_version_after) AS preceding_version
            FROM point.point_operations WHERE account_version_after IS NOT NULL
        ) AS version_chain WHERE account_version_before <> preceding_version
    ) OR EXISTS (
        SELECT 1 FROM point.point_accounts
        WHERE version <> COALESCE((SELECT MAX(account_version_after) FROM point.point_operations
            WHERE account_member_id = point_accounts.member_id), 0)
    ) THEN
        RAISE EXCEPTION 'Point operation replay evidence is missing or invalid';
    END IF;
END;
$replay_migration$;

ALTER TABLE point.point_reservations
    ADD CONSTRAINT point_reservations_member_id_id_unique UNIQUE (member_id, id);

ALTER TABLE point.point_operations
    ADD CONSTRAINT point_operations_target_reservation_fk FOREIGN KEY (member_id, target_reservation_id)
        REFERENCES point.point_reservations (member_id, id) DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT point_operations_replay_evidence_check CHECK (
        (account_version_after IS NULL OR operation_occurred_at IS NOT NULL)
        AND (operation_occurred_at IS NULL OR (
            isfinite(operation_occurred_at) AND isfinite(completed_at) AND operation_occurred_at <= completed_at))
        AND (target_reservation_id IS NULL OR (
            operation_occurred_at IS NOT NULL AND account_member_id IS NOT NULL
            AND kind IN ('reserve', 'release', 'OrderAccepted', 'OrderShipped', 'OrderCancelled')))
        AND (account_version_after IS NULL OR kind NOT IN ('reserve', 'release', 'OrderAccepted', 'OrderCancelled')
            OR target_reservation_id IS NOT NULL)
        AND (
            (release_mode IS NULL AND target_order_id IS NULL AND (kind <> 'release' OR target_reservation_id IS NULL))
            OR (kind = 'release' AND target_reservation_id IS NOT NULL AND release_mode IS NOT NULL
                AND ((release_mode = 'CHECKOUT_COMPENSATION' AND target_order_id IS NULL)
                    OR (release_mode = 'ORDER_CANCELLED' AND target_order_id IS NOT NULL))))
        AND ((account_version_after IS NOT NULL AND kind = 'adjust'
                AND adjustment_kind IS NOT NULL AND adjustment_kind IN ('NEW_EARN', 'CORRECTION'))
            OR ((account_version_after IS NULL OR kind <> 'adjust') AND adjustment_kind IS NULL))
    );
