package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.domain.valueobject.PointAccountState;
import jakarta.validation.ConstraintViolationException;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcPointAccountRepository implements PointAccountRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;

    public JdbcPointAccountRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<PointAccount> findById(UUID memberId) {
        return jdbcTemplate.query("""
                WITH ledger_totals AS (
                    SELECT member_id, SUM(balance_delta) AS balance_sum, SUM(reserved_delta) AS reserved_sum,
                           SUM(available_principal_delta) AS principal_sum, SUM(realized_debt_delta) AS debt_sum
                    FROM point.point_transactions WHERE member_id = :memberId GROUP BY member_id
                ), first_earns AS (
                    SELECT member_id, epoch, MIN(occurred_at) AS opened_at FROM point.point_transactions
                    WHERE member_id = :memberId AND kind = 'EARN' GROUP BY member_id, epoch
                )
                SELECT point_accounts.member_id, point_accounts.balance, point_accounts.reserved,
                       point_accounts.available_principal, point_accounts.realized_debt, point_accounts.state,
                       point_accounts.version, point_accounts.current_epoch, point_validity_periods.epoch,
                       point_validity_periods.last_earned_on, point_validity_periods.valid_through,
                       point_validity_periods.closed_at, first_earns.opened_at,
                       COALESCE(ledger_totals.balance_sum, 0) AS balance_sum,
                       COALESCE(ledger_totals.reserved_sum, 0) AS reserved_sum,
                       COALESCE(ledger_totals.principal_sum, 0) AS principal_sum,
                       COALESCE(ledger_totals.debt_sum, 0) AS debt_sum
                FROM point.point_accounts
                LEFT JOIN point.point_validity_periods ON point_validity_periods.member_id = point_accounts.member_id
                LEFT JOIN first_earns ON first_earns.member_id = point_validity_periods.member_id
                    AND first_earns.epoch = point_validity_periods.epoch
                LEFT JOIN ledger_totals ON ledger_totals.member_id = point_accounts.member_id
                WHERE point_accounts.member_id = :memberId
                ORDER BY point_validity_periods.epoch
                """, Map.of("memberId", memberId), JdbcPointAccountRepository::mapAccount);
    }

    @Override
    public Optional<PointAccount> findByIdForUpdate(UUID memberId) {
        requireWriteTransaction();
        List<UUID> locked = jdbcTemplate.queryForList("""
                SELECT member_id FROM point.point_accounts WHERE member_id = :memberId FOR UPDATE
                """, Map.of("memberId", memberId), UUID.class);
        return locked.isEmpty() ? Optional.empty() : findById(memberId);
    }

    static void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Integer.valueOf(TransactionDefinition.ISOLATION_READ_COMMITTED)
                    .equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())) {
            throw new IllegalStateException("Point writes require a READ COMMITTED transaction");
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
                if (opened == null) {
                    throw new IllegalStateException("Stored validity period lacks first earn");
                }
                LocalDate lastEarnedOn = rows.getObject("last_earned_on", LocalDate.class);
                LocalDate validThrough = rows.getObject("valid_through", LocalDate.class);
                try {
                    periods.add(new PointValidityPeriod(periodEpoch, opened.toInstant(), lastEarnedOn,
                            validThrough, closed == null ? null : closed.toInstant()));
                } catch (IllegalArgumentException | ConstraintViolationException exception) {
                    throw new IllegalStateException("Stored validity period is invalid", exception);
                }
            }
        } while (rows.next());
        PointAccountState accountState = switch (state) {
            case "ACTIVE" -> PointAccountState.ACTIVE;
            case "PREPARED" -> PointAccountState.PREPARED;
            case "CLOSED" -> PointAccountState.CLOSED;
            default -> throw new IllegalStateException("Stored point state is invalid");
        };
        try {
            return Optional.of(new PointAccount(memberId, balance, principal, debt, reserved,
                    accountState, version, epoch, periods, List.of()));
        } catch (IllegalArgumentException | ConstraintViolationException | ArithmeticException exception) {
            throw new IllegalStateException("Stored point account is invalid", exception);
        }
    }
}
