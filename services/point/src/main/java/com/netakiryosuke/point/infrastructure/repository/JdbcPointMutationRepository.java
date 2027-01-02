package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointLedgerDelta;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.entity.PointReservation;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.domain.repository.PointMutationRepository;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.infrastructure.dao.PointMutationDao;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcPointMutationRepository implements PointMutationRepository {
    private final PointMutationDao pointMutationDao;
    private final PointAccountRepository accountRepository;

    public JdbcPointMutationRepository(PointMutationDao pointMutationDao, PointAccountRepository accountRepository) {
        this.pointMutationDao = pointMutationDao;
        this.accountRepository = accountRepository;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PointMutationRecord save(PointMutationRecord pointMutationRecord) {
        requireTimestampPrecision(pointMutationRecord);
        PointAccount before = pointMutationRecord.mutation().before();
        PointAccount after = pointMutationRecord.mutation().account();
        Optional<PointAccount> loaded = accountRepository.findByIdForUpdate(before.memberId());
        if (loaded.isEmpty()) {
            if (!before.equals(PointAccount.empty(before.memberId())) || pointMutationRecord.kind() != PointOperationKind.ORDER_SHIPPED) {
                throw new IllegalStateException("Point account not found");
            }
            pointMutationDao.insertAccount(before);
        } else if (!sameSnapshot(loaded.orElseThrow(), before)) {
            throw new IllegalStateException("Point account snapshot conflict");
        }

        pointMutationDao.insertOperation(pointMutationRecord);
        persistPeriods(before, after);
        persistReservations(before, after);
        for (int index = 0; index < pointMutationRecord.mutation().ledger().size(); index++) {
            pointMutationDao.insertTransaction(pointMutationRecord, index);
            for (PointLedgerDelta.PrincipalChange change : pointMutationRecord.mutation().ledger().get(index).principalChanges()) {
                pointMutationDao.insertPrincipalChange(pointMutationRecord.transactionIds().get(index), change);
            }
        }
        pointMutationDao.updateAccount(after, before.version());
        if (!sameSnapshot(accountRepository.findByIdForUpdate(after.memberId()).orElseThrow(), after)) {
            throw new IllegalStateException("Point account persistence differs from mutation");
        }
        return pointMutationRecord;
    }

    private static boolean sameSnapshot(PointAccount first, PointAccount second) {
        return first.memberId().equals(second.memberId())
                && first.balance() == second.balance()
                && first.reserved() == second.reserved()
                && first.availablePrincipal() == second.availablePrincipal()
                && first.realizedDebt() == second.realizedDebt()
                && first.state() == second.state()
                && first.version() == second.version()
                && Objects.equals(first.currentEpoch(), second.currentEpoch())
                && first.validityPeriods().equals(second.validityPeriods())
                && new HashSet<>(first.reservations()).equals(new HashSet<>(second.reservations()));
    }

    private void persistReservations(PointAccount before, PointAccount after) {
        Map<UUID, PointReservation> previous = new HashMap<>();
        before.reservations().forEach(reservation -> previous.put(reservation.id(), reservation));
        for (PointReservation reservation : after.reservations()) {
            PointReservation existing = previous.remove(reservation.id());
            if (existing == null) {
                pointMutationDao.insertReservation(reservation);
            } else if (!existing.equals(reservation)) {
                pointMutationDao.updateReservationPrincipal(reservation, existing.version());
            }
        }
        if (!previous.isEmpty()) {
            throw new IllegalStateException("Point reservation history cannot be removed");
        }
    }

    private void persistPeriods(PointAccount before, PointAccount after) {
        Map<Long, PointValidityPeriod> previous = new HashMap<>();
        before.validityPeriods().forEach(period -> previous.put(period.epoch(), period));
        for (PointValidityPeriod period : after.validityPeriods()) {
            PointValidityPeriod existing = previous.remove(period.epoch());
            if (existing == null) {
                pointMutationDao.insertPeriod(after.memberId(), period);
            } else if (!existing.equals(period)) {
                pointMutationDao.updatePeriod(after.memberId(), period);
            }
        }
        if (!previous.isEmpty()) {
            throw new IllegalStateException("Point validity history cannot be removed");
        }
    }

    private static void requireTimestampPrecision(PointMutationRecord record) {
        requireTimestampPrecision(record.completedAt());
        record.mutation().ledger().forEach(delta -> requireTimestampPrecision(delta.occurredAt()));
        record.mutation().account().reservations().forEach(reservation -> requireTimestampPrecision(reservation.reservedAt()));
        for (PointValidityPeriod period : record.mutation().account().validityPeriods()) {
            requireTimestampPrecision(period.openedAt());
            if (period.closedAt() != null) {
                requireTimestampPrecision(period.closedAt());
            }
        }
    }

    private static void requireTimestampPrecision(Instant instant) {
        if (instant.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Point timestamp exceeds PostgreSQL precision");
        }
    }
}
