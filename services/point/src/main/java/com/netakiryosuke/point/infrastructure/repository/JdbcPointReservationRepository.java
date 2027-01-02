package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointReservation;
import com.netakiryosuke.point.domain.repository.PointReservationRepository;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import com.netakiryosuke.point.infrastructure.dao.PointReservationDao;
import jakarta.validation.ConstraintViolationException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPointReservationRepository implements PointReservationRepository {
    private final PointReservationDao pointReservationDao;

    public JdbcPointReservationRepository(PointReservationDao pointReservationDao) {
        this.pointReservationDao = pointReservationDao;
    }

    @Override
    public Optional<PointReservation> findById(UUID reservationId) {
        return pointReservationDao.selectById(reservationId).map(JdbcPointReservationRepository::restore);
    }

    @Override
    public Optional<PointReservation> findByCheckoutIdAndAttemptId(UUID checkoutId, UUID attemptId) {
        return pointReservationDao.selectByCheckoutIdAndAttemptId(checkoutId, attemptId)
                .map(JdbcPointReservationRepository::restore);
    }

    private static PointReservation restore(PointReservationDao.ReservationRow row) {
        try {
            return new PointReservation(row.id(), row.memberId(), row.reservationKey(), row.checkoutId(),
                    row.attemptId(), row.orderId(), row.amount(), row.protectedPrincipal(), row.reservedAt().toInstant(),
                    row.epoch(), PointReservationState.valueOf(row.state()), row.version());
        } catch (IllegalArgumentException | ConstraintViolationException exception) {
            throw new IllegalStateException("Stored point reservation is invalid", exception);
        }
    }
}
