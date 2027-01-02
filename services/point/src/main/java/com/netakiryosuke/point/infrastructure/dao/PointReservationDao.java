package com.netakiryosuke.point.infrastructure.dao;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PointReservationDao {
    private final JdbcClient jdbcClient;

    public PointReservationDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<ReservationRow> selectById(UUID reservationId) {
        return jdbcClient.sql("""
                SELECT id,
                       member_id,
                       reservation_key,
                       checkout_id,
                       attempt_id,
                       order_id,
                       amount,
                       protected_principal,
                       reserved_at,
                       epoch,
                       state,
                       version
                FROM point.point_reservations
                WHERE id = :reservationId
                """)
                .param("reservationId", reservationId)
                .query(ReservationRow.class).optional();
    }

    public Optional<ReservationRow> selectByCheckoutIdAndAttemptId(UUID checkoutId, UUID attemptId) {
        return jdbcClient.sql("""
                SELECT id,
                       member_id,
                       reservation_key,
                       checkout_id,
                       attempt_id,
                       order_id,
                       amount,
                       protected_principal,
                       reserved_at,
                       epoch,
                       state,
                       version
                FROM point.point_reservations
                WHERE checkout_id = :checkoutId AND attempt_id = :attemptId
                """)
                .param("checkoutId", checkoutId)
                .param("attemptId", attemptId)
                .query(ReservationRow.class).optional();
    }

    public record ReservationRow(UUID id, UUID memberId, String reservationKey, UUID checkoutId,
            UUID attemptId, UUID orderId, long amount, long protectedPrincipal, OffsetDateTime reservedAt,
            long epoch, String state, long version) {
        @Override
        public String toString() {
            return "ReservationRow[redacted]";
        }
    }
}
