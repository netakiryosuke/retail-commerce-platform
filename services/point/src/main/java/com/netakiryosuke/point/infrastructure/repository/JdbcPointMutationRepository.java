package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.domain.repository.PointMutationRepository;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.infrastructure.dao.PointMutationDao;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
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
        } else if (!loaded.orElseThrow().equals(before)) {
            throw new IllegalStateException("Point account snapshot conflict");
        }

        pointMutationDao.insertOperation(pointMutationRecord);
        persistPeriods(before, after);
        for (int index = 0; index < pointMutationRecord.mutation().ledger().size(); index++) {
            pointMutationDao.insertTransaction(pointMutationRecord, index);
        }
        pointMutationDao.updateAccount(after, before.version());
        if (!accountRepository.findByIdForUpdate(after.memberId()).orElseThrow().equals(after)) {
            throw new IllegalStateException("Point account persistence differs from mutation");
        }
        return pointMutationRecord;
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
