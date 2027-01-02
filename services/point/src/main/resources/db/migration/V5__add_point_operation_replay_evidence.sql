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
    AND SUBSTRING(CAST(point_reservations.id AS VARCHAR(36)) FROM 15 FOR 1) = '7'
    AND SUBSTRING(CAST(point_reservations.id AS VARCHAR(36)) FROM 20 FOR 1) IN ('8', '9', 'a', 'b')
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
        RAISE EXCEPTION USING ERRCODE = '23514', CONSTRAINT = 'point_operations_replay_evidence_check',
            MESSAGE = 'Point operation replay evidence is missing or invalid';
    END IF;
    IF EXISTS (
        WITH ledger_evidence AS (
            SELECT point_transactions.id, point_transactions.member_id, point_transactions.kind,
                   point_transactions.balance_delta, point_transactions.reserved_delta, point_transactions.epoch,
                   point_transactions.available_principal_delta, point_transactions.realized_debt_delta,
                   point_transactions.resulting_balance, point_transactions.resulting_reserved,
                   COALESCE((SELECT SUM(principal_delta) FROM point.point_reservation_principal_changes
                       WHERE transaction_id = point_transactions.id), 0) AS principal_delta,
                   SUM(point_transactions.balance_delta) OVER causal_order AS balance,
                   SUM(point_transactions.reserved_delta) OVER causal_order AS reserved,
                   SUM(point_transactions.available_principal_delta) OVER causal_order AS available_principal,
                   SUM(point_transactions.realized_debt_delta) OVER causal_order AS realized_debt,
                   MAX(point_transactions.epoch) FILTER (WHERE point_transactions.kind = 'EARN')
                       OVER causal_order AS current_earned_epoch
            FROM point.point_transactions
            INNER JOIN point.point_operations ON point_operations.operation_key = point_transactions.operation_key
            WINDOW causal_order AS (PARTITION BY point_transactions.member_id
                ORDER BY point_operations.account_version_after, point_transactions.sequence
                ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)
        ), account_totals AS (
            SELECT member_id, SUM(balance_delta) AS balance, SUM(reserved_delta) AS reserved,
                   SUM(available_principal_delta) AS available_principal, SUM(realized_debt_delta) AS realized_debt
            FROM point.point_transactions GROUP BY member_id
        ), principal_evidence AS (
            SELECT point_reservation_principal_changes.reservation_id,
                   point_reservation_principal_changes.resulting_principal,
                   point_reservations.amount, point_reservations.reserved_at,
                   point_operations.account_version_after AS change_version,
                   LEAD(point_operations.account_version_after) OVER reservation_order AS next_change_version,
                   point_reservations.member_id AS reservation_member_id,
                   point_transactions.member_id AS transaction_member_id,
                   SUM(point_reservation_principal_changes.principal_delta) OVER reservation_order AS principal
            FROM point.point_reservation_principal_changes
            INNER JOIN point.point_transactions ON point_transactions.id = point_reservation_principal_changes.transaction_id
            INNER JOIN point.point_operations ON point_operations.operation_key = point_transactions.operation_key
            INNER JOIN point.point_reservations ON point_reservations.id = point_reservation_principal_changes.reservation_id
            WINDOW reservation_order AS (PARTITION BY point_reservation_principal_changes.reservation_id
                ORDER BY point_operations.account_version_after, point_transactions.sequence
                ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)
        ), revoke_allocations AS (
            SELECT point_transactions.id AS transaction_id, principal_evidence.reservation_id, principal_evidence.principal,
                   -CAST(point_transactions.balance_delta AS NUMERIC) + point_transactions.available_principal_delta AS remaining,
                   COALESCE(SUM(principal_evidence.principal) OVER (
                       PARTITION BY point_transactions.id
                       ORDER BY principal_evidence.reserved_at DESC, CAST(principal_evidence.reservation_id AS VARCHAR(36)) COLLATE "C"
                       ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING), 0) AS preceding_principal
            FROM point.point_transactions
            INNER JOIN point.point_operations ON point_operations.operation_key = point_transactions.operation_key
            INNER JOIN principal_evidence ON principal_evidence.reservation_member_id = point_transactions.member_id
                AND principal_evidence.change_version < point_operations.account_version_after
                AND (principal_evidence.next_change_version IS NULL
                    OR principal_evidence.next_change_version >= point_operations.account_version_after)
            WHERE point_transactions.kind = 'REVOKE'
        ), reservation_totals AS (
            SELECT point_reservation_principal_changes.reservation_id,
                   SUM(point_reservation_principal_changes.principal_delta) AS principal,
                   COUNT(*) - 1 AS version,
                   COUNT(*) FILTER (WHERE point_transactions.kind = 'RESERVE') AS creation_count
            FROM point.point_reservation_principal_changes
            INNER JOIN point.point_transactions ON point_transactions.id = point_reservation_principal_changes.transaction_id
            GROUP BY point_reservation_principal_changes.reservation_id
        ), reservation_account_totals AS (
            SELECT member_id, SUM(amount) AS reserved, SUM(protected_principal) AS protected_principal
            FROM point.point_reservations GROUP BY member_id
        ), period_evidence AS (
            SELECT member_id, epoch,
                   COUNT(*) FILTER (WHERE kind = 'EARN') AS earn_count,
                   MIN(occurred_at) FILTER (WHERE kind = 'EARN') AS first_earned_at,
                   MAX(occurred_at) FILTER (WHERE kind = 'EARN') AS last_earned_at,
                   COUNT(*) FILTER (WHERE kind = 'EXPIRE') AS expire_count,
                   MAX(occurred_at) FILTER (WHERE kind = 'EXPIRE') AS closed_at
            FROM point.point_transactions WHERE epoch IS NOT NULL GROUP BY member_id, epoch
        ), period_origins AS (
            SELECT DISTINCT ON (point_transactions.member_id, point_transactions.epoch)
                   point_transactions.member_id, point_transactions.epoch, point_transactions.occurred_at
            FROM point.point_transactions
            INNER JOIN point.point_operations ON point_operations.operation_key = point_transactions.operation_key
            WHERE point_transactions.kind = 'EARN'
            ORDER BY point_transactions.member_id, point_transactions.epoch,
                point_operations.account_version_after, point_transactions.sequence
        ), operation_history AS (
            SELECT point_operations.member_id, point_operations.account_version_after,
                   point_operations.kind AS operation_kind,
                   MIN(point_transactions.occurred_at) AS occurred_at,
                   CAST(MIN(point_transactions.occurred_at) AT TIME ZONE 'Asia/Tokyo' AS DATE) AS business_day,
                   MAX(point_transactions.epoch) FILTER (WHERE point_transactions.kind <> 'EXPIRE') AS action_epoch,
                   MAX(point_transactions.epoch) FILTER (WHERE point_transactions.kind = 'EXPIRE') AS expired_epoch,
                   COUNT(*) FILTER (WHERE point_transactions.kind = 'EXPIRE') AS expiration_count
            FROM point.point_operations
            INNER JOIN point.point_transactions ON point_transactions.operation_key = point_operations.operation_key
            WHERE point_operations.account_version_after IS NOT NULL
            GROUP BY point_operations.member_id, point_operations.account_version_after, point_operations.kind
        ), preceding_operations AS (
            SELECT operation_history.*,
                   MAX(account_version_after) FILTER (WHERE operation_kind = 'OrderShipped') OVER prior_operations AS prior_earn_version,
                   MAX(account_version_after) FILTER (WHERE expiration_count > 0) OVER prior_operations AS prior_expire_version
            FROM operation_history
            WINDOW prior_operations AS (PARTITION BY member_id ORDER BY account_version_after
                ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING)
        ), operation_clock AS (
            SELECT preceding_operations.*,
                   prior_earn.action_epoch AS prior_epoch,
                   prior_earn.business_day AS prior_earned_on,
                   prior_origin.occurred_at AS prior_opened_at,
                   prior_expire.occurred_at AS prior_closed_at,
                   prior_earn.action_epoch IS NOT NULL
                       AND prior_expire.expired_epoch IS DISTINCT FROM prior_earn.action_epoch AS prior_open,
                   CASE WHEN prior_earn.action_epoch IS NOT NULL
                       AND prior_expire.expired_epoch IS DISTINCT FROM prior_earn.action_epoch
                       THEN preceding_operations.business_day > CAST(prior_earn.business_day + INTERVAL '1 year' AS DATE)
                       ELSE FALSE END AS expiration_due
            FROM preceding_operations
            LEFT JOIN operation_history AS prior_earn ON prior_earn.member_id = preceding_operations.member_id
                AND prior_earn.account_version_after = preceding_operations.prior_earn_version
            LEFT JOIN operation_history AS prior_expire ON prior_expire.member_id = preceding_operations.member_id
                AND prior_expire.account_version_after = preceding_operations.prior_expire_version
            LEFT JOIN period_origins AS prior_origin ON prior_origin.member_id = preceding_operations.member_id
                AND prior_origin.epoch = prior_earn.action_epoch
        )
        SELECT 1 FROM ledger_evidence
        WHERE balance_delta <> available_principal_delta - CAST(realized_debt_delta AS NUMERIC) + principal_delta
            OR balance <> resulting_balance OR reserved <> resulting_reserved
            OR available_principal NOT BETWEEN 0 AND 9007199254740991
            OR realized_debt NOT BETWEEN 0 AND 9007199254740991
            OR (available_principal > 0 AND realized_debt > 0)
            OR epoch IS DISTINCT FROM current_earned_epoch
            OR (kind <> 'REVOKE' AND epoch IS NULL)
            OR (kind = 'EXPIRE' AND available_principal <> 0)
            OR (kind = 'EARN' AND realized_debt_delta <> -LEAST(realized_debt - realized_debt_delta, balance_delta))
            OR (kind = 'REVOKE' AND available_principal_delta <>
                -LEAST(available_principal - available_principal_delta, -CAST(balance_delta AS NUMERIC)))
            OR (kind = 'RESERVE' AND reserved > balance)
        UNION ALL
        SELECT 1 FROM operation_clock
        WHERE expiration_count <> CASE WHEN expiration_due THEN 1 ELSE 0 END
            OR (expiration_due AND expired_epoch IS DISTINCT FROM prior_epoch)
            OR (operation_kind = 'OrderShipped' AND (
                action_epoch IS DISTINCT FROM CASE WHEN prior_open AND NOT expiration_due THEN prior_epoch
                    ELSE COALESCE(prior_epoch, 0) + 1 END
                OR (prior_open AND NOT expiration_due AND (
                    business_day < prior_earned_on OR occurred_at < prior_opened_at))
                OR (NOT prior_open AND prior_epoch IS NOT NULL AND occurred_at < prior_closed_at)))
            OR (operation_kind = 'reserve' AND (NOT prior_open OR expiration_due OR occurred_at < prior_opened_at))
        UNION ALL
        SELECT 1 FROM principal_evidence
        WHERE reservation_member_id <> transaction_member_id
            OR principal <> resulting_principal OR principal NOT BETWEEN 0 AND amount
        UNION ALL
        SELECT 1 FROM revoke_allocations
        LEFT JOIN point.point_reservation_principal_changes
            ON point_reservation_principal_changes.transaction_id = revoke_allocations.transaction_id
            AND point_reservation_principal_changes.reservation_id = revoke_allocations.reservation_id
        WHERE COALESCE(point_reservation_principal_changes.principal_delta, 0) <>
            -LEAST(revoke_allocations.principal, GREATEST(revoke_allocations.remaining - revoke_allocations.preceding_principal, 0))
        UNION ALL
        SELECT 1 FROM point.point_reservations
        LEFT JOIN reservation_totals ON reservation_totals.reservation_id = point_reservations.id
        WHERE reservation_totals.reservation_id IS NULL OR reservation_totals.creation_count <> 1
            OR reservation_totals.principal <> point_reservations.protected_principal
            OR reservation_totals.version <> point_reservations.version
            OR point_reservations.state <> 'HELD' OR point_reservations.order_id IS NOT NULL
        UNION ALL
        SELECT 1 FROM point.point_accounts
        LEFT JOIN account_totals ON account_totals.member_id = point_accounts.member_id
        LEFT JOIN reservation_account_totals ON reservation_account_totals.member_id = point_accounts.member_id
        WHERE point_accounts.state <> 'ACTIVE'
            OR point_accounts.balance <> COALESCE(account_totals.balance, 0)
            OR point_accounts.reserved <> COALESCE(account_totals.reserved, 0)
            OR point_accounts.available_principal <> COALESCE(account_totals.available_principal, 0)
            OR point_accounts.realized_debt <> COALESCE(account_totals.realized_debt, 0)
            OR point_accounts.reserved <> COALESCE(reservation_account_totals.reserved, 0)
            OR point_accounts.balance <> CAST(point_accounts.available_principal AS NUMERIC)
                - point_accounts.realized_debt + COALESCE(reservation_account_totals.protected_principal, 0)
            OR (point_accounts.available_principal > 0 AND NOT EXISTS (
                SELECT 1 FROM point.point_validity_periods WHERE member_id = point_accounts.member_id
                    AND epoch = point_accounts.current_epoch AND closed_at IS NULL))
            OR point_accounts.current_epoch IS DISTINCT FROM (
                SELECT MAX(epoch) FROM point.point_validity_periods WHERE member_id = point_accounts.member_id)
            OR COALESCE((SELECT MAX(epoch) FROM point.point_validity_periods
                WHERE member_id = point_accounts.member_id), 0) <>
                (SELECT COUNT(*) FROM point.point_validity_periods WHERE member_id = point_accounts.member_id)
        UNION ALL
        SELECT 1 FROM point.point_validity_periods
        LEFT JOIN period_evidence ON period_evidence.member_id = point_validity_periods.member_id
            AND period_evidence.epoch = point_validity_periods.epoch
        LEFT JOIN period_origins ON period_origins.member_id = point_validity_periods.member_id
            AND period_origins.epoch = point_validity_periods.epoch
        LEFT JOIN point.point_validity_periods AS previous_period ON previous_period.member_id = point_validity_periods.member_id
            AND previous_period.epoch = point_validity_periods.epoch - 1
        WHERE period_evidence.earn_count IS NULL OR period_evidence.earn_count = 0
            OR period_origins.occurred_at IS DISTINCT FROM period_evidence.first_earned_at
            OR (point_validity_periods.epoch > 1 AND (previous_period.closed_at IS NULL
                OR previous_period.closed_at > period_origins.occurred_at))
            OR point_validity_periods.last_earned_on <> CAST(period_evidence.last_earned_at AT TIME ZONE 'Asia/Tokyo' AS DATE)
            OR period_evidence.expire_count > 1
            OR point_validity_periods.closed_at IS DISTINCT FROM period_evidence.closed_at
            OR period_evidence.closed_at <= period_evidence.last_earned_at
    ) THEN
        RAISE EXCEPTION USING ERRCODE = '23514', CONSTRAINT = 'point_operations_replay_evidence_check',
            MESSAGE = 'Point operation replay evidence is missing or invalid';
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
