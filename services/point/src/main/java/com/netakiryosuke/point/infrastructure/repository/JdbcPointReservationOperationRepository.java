package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointReservationOperation;
import com.netakiryosuke.point.domain.repository.PointReservationOperationRepository;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.infrastructure.dao.PointReservationOperationDao;
import jakarta.validation.ConstraintViolationException;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPointReservationOperationRepository implements PointReservationOperationRepository {
    private final PointReservationOperationDao pointReservationOperationDao;

    public JdbcPointReservationOperationRepository(PointReservationOperationDao pointReservationOperationDao) {
        this.pointReservationOperationDao = pointReservationOperationDao;
    }

    @Override
    public Optional<PointReservationOperation> findById(String operationKey) {
        return pointReservationOperationDao.selectById(operationKey).map(row -> {
            try {
                PointOperationKind kind = switch (row.kind()) {
                    case "reserve" -> PointOperationKind.RESERVE;
                    case "release" -> PointOperationKind.RELEASE;
                    default -> throw new IllegalStateException("Stored operation is not a reservation operation");
                };
                return new PointReservationOperation(row.operationKey(), row.memberId(), kind, row.inputHash(),
                        row.resultRef(), row.completedAt().toInstant(), row.targetReservationId(), row.accountVersionAfter());
            } catch (IllegalArgumentException | ConstraintViolationException exception) {
                throw new IllegalStateException("Stored reservation operation is invalid", exception);
            }
        });
    }
}
