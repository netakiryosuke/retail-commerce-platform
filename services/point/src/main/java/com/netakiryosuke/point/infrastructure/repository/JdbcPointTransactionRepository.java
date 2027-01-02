package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointTransaction;
import com.netakiryosuke.point.domain.repository.PointTransactionRepository;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import com.netakiryosuke.point.infrastructure.dao.PointTransactionDao;
import jakarta.validation.ConstraintViolationException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPointTransactionRepository implements PointTransactionRepository {
    private final PointTransactionDao pointTransactionDao;

    public JdbcPointTransactionRepository(PointTransactionDao pointTransactionDao) {
        this.pointTransactionDao = pointTransactionDao;
    }

    @Override
    public Optional<PointTransaction> findById(UUID pointTransactionId) {
        return pointTransactionDao.selectById(pointTransactionId).map(row -> {
            try {
                return new PointTransaction(row.id(), row.memberId(), PointTransactionKind.valueOf(row.kind()),
                        row.balanceDelta(), row.reservedDelta(), row.availablePrincipalDelta(),
                        row.realizedDebtDelta(), row.resultingBalance(), row.resultingReserved(),
                        row.epoch(), row.occurredAt().toInstant(), row.operationRef(), row.sequence(),
                        row.actorRef(), row.reasonCode());
            } catch (IllegalArgumentException | ConstraintViolationException exception) {
                throw new IllegalStateException("Stored point transaction is invalid", exception);
            }
        });
    }
}
