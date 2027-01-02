package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointReservation;
import com.netakiryosuke.point.domain.entity.PointReservationOperation;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import com.netakiryosuke.point.infrastructure.dao.PointReservationDao;
import com.netakiryosuke.point.infrastructure.dao.PointReservationOperationDao;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JdbcPointReservationLookupTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2027-01-01T00:00:00Z");
    private final PointReservationDao reservationDao = Mockito.mock(PointReservationDao.class);
    private final PointReservationOperationDao operationDao = Mockito.mock(PointReservationOperationDao.class);
    private final JdbcPointReservationRepository reservations = new JdbcPointReservationRepository(reservationDao);
    private final JdbcPointReservationOperationRepository operations = new JdbcPointReservationOperationRepository(operationDao);

    @Test
    @DisplayName("予約属性は現在の保存値をそのまま復元する")
    void restoresReservation() {
        // Given
        UUID id = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID checkout = UUID.randomUUID();
        UUID attempt = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        PointReservationDao.ReservationRow row = new PointReservationDao.ReservationRow(id, member, "reservation-key",
                checkout, attempt, order, 100, 0, NOW, 2, "RELEASED", 3);
        Mockito.when(reservationDao.selectById(id)).thenReturn(Optional.of(row));
        Mockito.when(reservationDao.selectByCheckoutIdAndAttemptId(checkout, attempt)).thenReturn(Optional.of(row));

        // When
        PointReservation expected = new PointReservation(id, member, "reservation-key", checkout, attempt,
                order, 100, 0, NOW.toInstant(), 2, PointReservationState.RELEASED, 3);

        // Then
        Assertions.assertThat(reservations.findById(id)).contains(expected);
        Assertions.assertThat(reservations.findByCheckoutIdAndAttemptId(checkout, attempt)).contains(expected);
    }

    @Test
    @DisplayName("不正な予約状態を不存在扱いしない")
    void rejectsInvalidReservation() {
        // Given
        UUID id = UUID.randomUUID();
        PointReservationDao.ReservationRow row = new PointReservationDao.ReservationRow(id, UUID.randomUUID(), "secret",
                UUID.randomUUID(), UUID.randomUUID(), null, 100, 10, NOW, 2, "RELEASED", 3);
        Mockito.when(reservationDao.selectById(id)).thenReturn(Optional.of(row));

        // When・Then
        Assertions.assertThatThrownBy(() -> reservations.findById(id))
                .isInstanceOf(IllegalStateException.class).hasMessage("Stored point reservation is invalid");
    }

    @Test
    @DisplayName("予約操作の入力ハッシュと確定結果の参照を変更せず復元する")
    void restoresOperation() {
        // Given
        UUID member = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        String key = "example";
        PointReservationOperationDao.OperationRow row = new PointReservationOperationDao.OperationRow(key, member, "reserve",
                "a".repeat(64), "fixed-result", NOW, reservation, 2L);
        Mockito.when(operationDao.selectById(key)).thenReturn(Optional.of(row));

        // When
        PointReservationOperation expected = new PointReservationOperation(key, member, PointOperationKind.RESERVE,
                "a".repeat(64), "fixed-result", NOW.toInstant(), reservation, 2L);

        // Then
        Assertions.assertThat(operations.findById(key)).contains(expected);
        Assertions.assertThat(expected.toString()).doesNotContain("fixed-result");
    }

    @Test
    @DisplayName("内部キーに別用途の操作があっても未実行と解釈しない")
    void rejectsUnexpectedOperationKind() {
        // Given
        PointReservationOperationDao.OperationRow row = new PointReservationOperationDao.OperationRow("key", UUID.randomUUID(),
                "OrderAccepted", "a".repeat(64), "result", NOW, UUID.randomUUID(), 2L);
        Mockito.when(operationDao.selectById("key")).thenReturn(Optional.of(row));

        // When・Then
        Assertions.assertThatThrownBy(() -> operations.findById("key"))
                .isInstanceOf(IllegalStateException.class);
    }
}
