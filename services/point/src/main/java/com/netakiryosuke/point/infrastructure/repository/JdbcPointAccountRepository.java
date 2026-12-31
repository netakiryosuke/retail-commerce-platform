package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.domain.valueobject.PointAccountState;
import jakarta.validation.ConstraintViolationException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class JdbcPointAccountRepository implements PointAccountRepository {
    private final JdbcClient jdbcClient;
    private final DataSource dataSource;
    private final TransactionTemplate mandatoryWriteTransaction;

    public JdbcPointAccountRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource);
        this.jdbcClient = JdbcClient.create(dataSource);
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource());
        transactionManager.setValidateExistingTransaction(true);
        mandatoryWriteTransaction = new TransactionTemplate(transactionManager);
        mandatoryWriteTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
        mandatoryWriteTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public Optional<PointAccount> findById(UUID memberId) {
        return jdbcClient.sql("""
                WITH ledger_rows AS (
                    SELECT point_transactions.member_id, point_transactions.operation_key, point_transactions.sequence,
                           point_transactions.kind, point_transactions.balance_delta, point_transactions.reserved_delta,
                           point_transactions.available_principal_delta, point_transactions.realized_debt_delta,
                           point_transactions.resulting_balance, point_transactions.resulting_reserved,
                           point_transactions.epoch, point_transactions.occurred_at, point_operations.account_version_after,
                           LAG(point_transactions.resulting_balance, 1, 0) OVER (
                               ORDER BY point_operations.account_version_after, point_transactions.sequence
                           ) AS prior_balance,
                           SUM(point_transactions.available_principal_delta) OVER (
                               ORDER BY point_operations.account_version_after, point_transactions.sequence
                               ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                           ) AS running_principal,
                           SUM(point_transactions.realized_debt_delta) OVER (
                               ORDER BY point_operations.account_version_after, point_transactions.sequence
                               ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                           ) AS running_debt
                    FROM point.point_transactions
                    INNER JOIN point.point_operations
                        ON point_operations.operation_key = point_transactions.operation_key
                        AND point_operations.account_member_id = point_transactions.member_id
                    WHERE point_transactions.member_id = :memberId
                ), ledger_totals AS (
                    SELECT member_id, SUM(balance_delta) AS balance_sum, SUM(reserved_delta) AS reserved_sum,
                           SUM(available_principal_delta) AS principal_sum, SUM(realized_debt_delta) AS debt_sum,
                           COUNT(*) AS ledger_count,
                           COUNT(*) FILTER (WHERE reserved_delta <> 0 OR resulting_reserved <> 0
                               OR balance_delta <> available_principal_delta - realized_debt_delta
                               OR resulting_balance - balance_delta NOT BETWEEN -9007199254740991 AND 9007199254740991
                               OR account_version_after IS NULL
                               OR resulting_balance - balance_delta <> prior_balance
                               OR running_principal NOT BETWEEN 0 AND 9007199254740991
                               OR running_debt NOT BETWEEN 0 AND 9007199254740991
                               OR (running_principal > 0 AND running_debt > 0)
                               OR resulting_balance <> running_principal - running_debt
                               OR NOT (
                                   (kind = 'EARN' AND epoch IS NOT NULL AND balance_delta > 0
                                       AND available_principal_delta >= 0 AND realized_debt_delta <= 0)
                                   OR (kind = 'REVOKE' AND balance_delta < 0
                                       AND available_principal_delta <= 0 AND realized_debt_delta >= 0)
                                   OR (kind = 'EXPIRE' AND epoch IS NOT NULL AND balance_delta <= 0
                                       AND balance_delta = available_principal_delta AND realized_debt_delta = 0
                                       AND running_principal = 0)
                               )) AS invalid_rows
                    FROM ledger_rows GROUP BY member_id
                ), operation_history AS (
                    SELECT operation_key, COUNT(*) AS entry_count, MIN(sequence) AS first_sequence,
                           MAX(sequence) AS last_sequence, MIN(occurred_at) AS first_at,
                           MAX(occurred_at) AS last_at,
                           COUNT(*) FILTER (WHERE kind = 'EARN') AS earn_count,
                           COUNT(*) FILTER (WHERE kind = 'REVOKE') AS revoke_count,
                           COUNT(*) FILTER (WHERE kind = 'EXPIRE' AND sequence = 1) AS initial_expiry
                    FROM ledger_rows GROUP BY operation_key
                ), version_history AS (
                    SELECT operation_key, account_version_before, account_version_after,
                           LAG(account_version_after, 1, 0) OVER (ORDER BY account_version_after) AS prior_version
                    FROM point.point_operations
                    WHERE account_member_id = :memberId AND account_version_after IS NOT NULL
                ), version_totals AS (
                    SELECT COALESCE(MAX(account_version_after), 0) AS final_version,
                           COUNT(*) FILTER (WHERE account_version_before <> prior_version) AS invalid_versions
                    FROM version_history
                ), invalid_operations AS (
                    SELECT COUNT(*) AS invalid_count
                    FROM version_history
                    INNER JOIN point.point_operations ON point_operations.operation_key = version_history.operation_key
                    LEFT JOIN operation_history ON operation_history.operation_key = version_history.operation_key
                    WHERE operation_history.operation_key IS NULL
                        OR operation_history.entry_count <> version_history.account_version_after - version_history.account_version_before
                        OR operation_history.first_sequence <> 1
                        OR operation_history.last_sequence <> operation_history.entry_count
                        OR operation_history.entry_count NOT BETWEEN 1 AND 2
                        OR operation_history.first_at <> operation_history.last_at
                        OR operation_history.last_at > point_operations.completed_at
                        OR operation_history.initial_expiry <> operation_history.entry_count - 1
                        OR NOT (
                            (point_operations.kind = 'OrderShipped' AND operation_history.earn_count = 1
                                AND operation_history.revoke_count = 0)
                            OR (point_operations.kind = 'ReturnRefunded' AND operation_history.revoke_count = 1
                                AND operation_history.earn_count = 0)
                        )
                ), epoch_earn_order AS (
                    SELECT occurred_at,
                           FIRST_VALUE(occurred_at) OVER (
                               PARTITION BY epoch ORDER BY account_version_after, sequence
                           ) AS initial_earned_at,
                           LAG(CAST(occurred_at AT TIME ZONE 'Asia/Tokyo' AS DATE)) OVER (
                               PARTITION BY epoch ORDER BY account_version_after, sequence
                           ) AS prior_earned_on
                    FROM ledger_rows WHERE kind = 'EARN'
                ), invalid_earn_order AS (
                    SELECT COUNT(*) FILTER (
                        WHERE occurred_at < initial_earned_at
                            OR CAST(occurred_at AT TIME ZONE 'Asia/Tokyo' AS DATE) < prior_earned_on
                    ) AS invalid_count
                    FROM epoch_earn_order
                ), epoch_earns AS (
                    SELECT epoch, account_version_after, sequence FROM ledger_rows WHERE kind = 'EARN'
                ), epoch_expiries AS (
                    SELECT epoch, account_version_after, sequence FROM ledger_rows WHERE kind = 'EXPIRE'
                ), invalid_epoch_order AS (
                    SELECT COUNT(*) AS invalid_count
                    FROM epoch_earns
                    INNER JOIN epoch_expiries ON epoch_expiries.epoch = epoch_earns.epoch - 1
                    WHERE (epoch_expiries.account_version_after, epoch_expiries.sequence)
                        >= (epoch_earns.account_version_after, epoch_earns.sequence)
                ), epoch_history AS (
                    SELECT member_id, epoch, MIN(occurred_at) FILTER (WHERE kind = 'EARN') AS opened_at,
                           MAX(CAST(occurred_at AT TIME ZONE 'Asia/Tokyo' AS DATE))
                               FILTER (WHERE kind = 'EARN') AS last_earn_date,
                           COUNT(*) FILTER (WHERE kind = 'EXPIRE') AS expiry_count,
                           MAX(occurred_at) FILTER (WHERE kind = 'EXPIRE') AS expired_at,
                           MAX(account_version_after) FILTER (WHERE kind = 'EARN') AS last_earn_version,
                           MIN(account_version_after) FILTER (WHERE kind = 'EXPIRE') AS expiry_version
                    FROM ledger_rows WHERE epoch IS NOT NULL GROUP BY member_id, epoch
                )
                SELECT point_accounts.member_id, point_accounts.balance, point_accounts.reserved,
                       point_accounts.available_principal, point_accounts.realized_debt, point_accounts.state,
                       point_accounts.version, point_accounts.current_epoch, point_validity_periods.epoch,
                       point_validity_periods.last_earned_on, point_validity_periods.valid_through,
                       point_validity_periods.closed_at, epoch_history.opened_at, epoch_history.last_earn_date,
                       epoch_history.expiry_count, epoch_history.expired_at,
                       epoch_history.last_earn_version, epoch_history.expiry_version,
                       COALESCE(ledger_totals.ledger_count, 0) AS ledger_count,
                       COALESCE(ledger_totals.invalid_rows, 0) AS invalid_rows,
                       invalid_operations.invalid_count, version_totals.final_version, version_totals.invalid_versions,
                       invalid_earn_order.invalid_count AS invalid_earn_order_count,
                       invalid_epoch_order.invalid_count AS invalid_epoch_order_count,
                       COALESCE(ledger_totals.balance_sum, 0) AS balance_sum,
                       COALESCE(ledger_totals.reserved_sum, 0) AS reserved_sum,
                       COALESCE(ledger_totals.principal_sum, 0) AS principal_sum,
                       COALESCE(ledger_totals.debt_sum, 0) AS debt_sum
                FROM point.point_accounts
                LEFT JOIN point.point_validity_periods ON point_validity_periods.member_id = point_accounts.member_id
                LEFT JOIN epoch_history ON epoch_history.member_id = point_validity_periods.member_id
                    AND epoch_history.epoch = point_validity_periods.epoch
                LEFT JOIN ledger_totals ON ledger_totals.member_id = point_accounts.member_id
                CROSS JOIN invalid_operations
                CROSS JOIN version_totals
                CROSS JOIN invalid_earn_order
                CROSS JOIN invalid_epoch_order
                WHERE point_accounts.member_id = :memberId
                ORDER BY point_validity_periods.epoch
                """).param("memberId", memberId).query((ResultSetExtractor<Optional<PointAccount>>) JdbcPointAccountRepository::mapAccount);
    }

    @Override
    public Optional<PointAccount> findByIdForUpdate(UUID memberId) {
        return inWriteTransaction(() -> {
            List<UUID> locked = jdbcClient.sql("""
                    SELECT member_id FROM point.point_accounts WHERE member_id = :memberId FOR UPDATE
                    """).param("memberId", memberId).query(UUID.class).list();
            return locked.isEmpty() ? Optional.empty() : findById(memberId);
        });
    }

    DataSource dataSource() {
        return dataSource;
    }

    <T> T inWriteTransaction(Supplier<T> operation) {
        // MANDATORY は同じDataSourceの実トランザクションを要求し、例外捕捉時も参加TXをrollback-onlyにする。
        return mandatoryWriteTransaction.execute(status -> {
            requireWriteTransaction();
            return operation.get();
        });
    }

    private void requireWriteTransaction() {
        DataSource dataSource = dataSource();
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Integer.valueOf(TransactionDefinition.ISOLATION_READ_COMMITTED)
                    .equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())
                || !(TransactionSynchronizationManager.getResource(dataSource) instanceof ConnectionHolder holder)
                || !holder.isSynchronizedWithTransaction()) {
            throw new IllegalStateException("Point writes require an enlisted READ COMMITTED transaction");
        }
        try {
            Connection connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.isReadOnly()
                    || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED
                    || !DataSourceUtils.isConnectionTransactional(connection, dataSource)) {
                throw new IllegalStateException("Point connection is not enlisted for writing");
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Point transaction connection could not be verified", exception);
        }
    }

    private static Optional<PointAccount> mapAccount(ResultSet rows) throws SQLException {
        if (!rows.next()) {
            return Optional.empty();
        }
        UUID memberId = rows.getObject("member_id", UUID.class);
        long balance = rows.getLong("balance");
        long reserved = rows.getLong("reserved");
        long principal = rows.getLong("available_principal");
        long debt = rows.getLong("realized_debt");
        long version = rows.getLong("version");
        Long epoch = rows.getObject("current_epoch", Long.class);
        String state = rows.getString("state");
        if (rows.getLong("invalid_rows") != 0 || rows.getLong("invalid_count") != 0
                || rows.getLong("invalid_versions") != 0 || rows.getLong("final_version") != version
                || rows.getLong("invalid_earn_order_count") != 0 || rows.getLong("invalid_epoch_order_count") != 0
                || rows.getLong("ledger_count") != version || reserved != 0 || !Objects.equals(state, "ACTIVE")) {
            throw new IllegalStateException("Stored point history is outside supported account movement");
        }
        if (rows.getBigDecimal("balance_sum").compareTo(BigDecimal.valueOf(balance)) != 0
                || rows.getBigDecimal("reserved_sum").compareTo(BigDecimal.valueOf(reserved)) != 0
                || rows.getBigDecimal("principal_sum").compareTo(BigDecimal.valueOf(principal)) != 0
                || rows.getBigDecimal("debt_sum").compareTo(BigDecimal.valueOf(debt)) != 0) {
            throw new IllegalStateException("Stored point totals differ from ledger");
        }
        List<PointValidityPeriod> periods = new ArrayList<>();
        do {
            Long periodEpoch = rows.getObject("epoch", Long.class);
            if (periodEpoch != null) {
                OffsetDateTime opened = rows.getObject("opened_at", OffsetDateTime.class);
                OffsetDateTime closed = rows.getObject("closed_at", OffsetDateTime.class);
                LocalDate lastEarnedOn = rows.getObject("last_earned_on", LocalDate.class);
                LocalDate validThrough = rows.getObject("valid_through", LocalDate.class);
                long expiryCount = rows.getLong("expiry_count");
                OffsetDateTime expiredAt = rows.getObject("expired_at", OffsetDateTime.class);
                Long lastEarnVersion = rows.getObject("last_earn_version", Long.class);
                Long expiryVersion = rows.getObject("expiry_version", Long.class);
                if (opened == null || lastEarnVersion == null
                        || (expiryVersion != null && lastEarnVersion >= expiryVersion) || !lastEarnedOn.equals(rows.getObject("last_earn_date", LocalDate.class))
                        || (closed == null && expiryCount != 0)
                        || (closed != null && (expiryCount != 1 || expiredAt == null
                            || !closed.toInstant().equals(expiredAt.toInstant())))) {
                    throw new IllegalStateException("Stored validity period differs from its history");
                }
                try {
                    periods.add(new PointValidityPeriod(periodEpoch, opened.toInstant(), lastEarnedOn,
                            validThrough, closed == null ? null : closed.toInstant()));
                } catch (IllegalArgumentException | ConstraintViolationException exception) {
                    throw new IllegalStateException("Stored validity period is invalid", exception);
                }
            }
        } while (rows.next());
        try {
            return Optional.of(new PointAccount(memberId, balance, principal, debt, reserved,
                    PointAccountState.ACTIVE, version, epoch, periods, List.of()));
        } catch (IllegalArgumentException | ConstraintViolationException | ArithmeticException exception) {
            throw new IllegalStateException("Stored point account is invalid", exception);
        }
    }
}
