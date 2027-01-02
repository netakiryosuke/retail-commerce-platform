package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.infrastructure.dao.PointAccountDao;
import com.netakiryosuke.point.infrastructure.dto.PointAccountHistoryRow;
import com.netakiryosuke.point.infrastructure.dto.PointAccountRow;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class JdbcPointAccountRepositoryTest {
    private final PointAccountDao pointAccountDao = Mockito.mock(PointAccountDao.class);
    private final JdbcPointAccountRepository repository = new JdbcPointAccountRepository(pointAccountDao);
    private final UUID memberId = UUID.randomUUID();

    @Test
    @DisplayName("口座行が存在しない場合は空を返す")
    void missingAccount() {
        // Given
        Mockito.when(pointAccountDao.selectById(memberId)).thenReturn(List.of());
        // When
        Optional<PointAccount> account = repository.findById(memberId);
        // Then
        Assertions.assertThat(account).isEmpty();
        Mockito.verify(pointAccountDao).selectById(memberId);
        Mockito.verifyNoMoreInteractions(pointAccountDao);
    }

    @Test
    @DisplayName("履歴のないゼロ口座を復元する")
    void rehydrateEmptyAccount() {
        // Given
        Mockito.when(pointAccountDao.selectById(memberId)).thenReturn(List.of(emptyRow(0)));
        // When
        Optional<PointAccount> account = repository.findById(memberId);
        // Then
        Assertions.assertThat(account).contains(PointAccount.empty(memberId));
        Mockito.verify(pointAccountDao).selectById(memberId);
        Mockito.verifyNoMoreInteractions(pointAccountDao);
    }

    @Test
    @DisplayName("保存残高が集約不変条件と不一致なら通常照会でも復元しない")
    void rejectsLedgerMismatch() {
        // Given
        Mockito.when(pointAccountDao.selectById(memberId)).thenReturn(List.of(emptyRow(1)));
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findById(memberId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Stored point account is invalid");
    }

    @Test
    @DisplayName("付与根拠行の必須数量および予約行の必須数量がnullなら通常照会を拒否する")
    void rejectsMalformedPresentRows() {
        // Given
        OffsetDateTime now = OffsetDateTime.parse("2027-01-01T00:00:00Z");
        PointAccountRow malformedPeriod = new PointAccountRow(memberId, 100, 0, 100, 0, "ACTIVE", 1, 1L, false,
                1L, LocalDate.of(2027, 1, 1), LocalDate.of(2028, 1, 1), null, now, now,
                null, "OrderShipped", 1L, now, null, null, null, null, null, null, null, null, null, null, null, null);
        PointAccountRow malformedReservation = new PointAccountRow(memberId, 100, 80, 20, 0, "ACTIVE", 2, 1L, false,
                null, null, null, null, null, null, null, null, null, null,
                UUID.randomUUID(), memberId, "fixture", UUID.randomUUID(), UUID.randomUUID(), null,
                null, 80L, now, 1L, "HELD", 0L);
        Mockito.when(pointAccountDao.selectById(memberId)).thenReturn(List.of(malformedPeriod), List.of(malformedReservation));

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findById(memberId))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> repository.findById(memberId))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verify(pointAccountDao, Mockito.times(2)).selectById(memberId);
        Mockito.verifyNoMoreInteractions(pointAccountDao);
    }

    @Test
    @DisplayName("原資履歴を持たない予約行を正常な空口座として復元しない")
    void rejectsReservationWithoutHistory() {
        // Given
        Mockito.when(pointAccountDao.lockById(memberId)).thenReturn(Optional.of(memberId));
        Mockito.when(pointAccountDao.selectHistoryById(memberId)).thenReturn(List.of(historyRow(1, null)));

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findByIdForUpdate(memberId))
                .isInstanceOf(IllegalStateException.class);
        InOrder inOrder = Mockito.inOrder(pointAccountDao);
        inOrder.verify(pointAccountDao).lockById(memberId);
        inOrder.verify(pointAccountDao).selectHistoryById(memberId);
        Mockito.verifyNoMoreInteractions(pointAccountDao);
    }

    @Test
    @DisplayName("履歴行が存在して必須通番や差分がnullの場合は更新ロック時に拒否する")
    void rejectsMalformedHistoryRow() {
        // Given
        Mockito.when(pointAccountDao.lockById(memberId)).thenReturn(Optional.of(memberId));
        Mockito.when(pointAccountDao.selectHistoryById(memberId)).thenReturn(List.of(historyRow(0, UUID.randomUUID())));

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findByIdForUpdate(memberId))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("ロック対象がなければ後続復元を呼ばない")
    void missingLockedAccount() {
        // Given
        Mockito.when(pointAccountDao.lockById(memberId)).thenReturn(Optional.empty());

        // When
        Optional<PointAccount> account = repository.findByIdForUpdate(memberId);

        // Then
        Assertions.assertThat(account).isEmpty();
        Mockito.verify(pointAccountDao).lockById(memberId);
        Mockito.verifyNoMoreInteractions(pointAccountDao);
    }

    private PointAccountRow emptyRow(long balance) {
        return new PointAccountRow(memberId, balance, 0, 0, 0, "ACTIVE", 0, null, false,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private PointAccountHistoryRow historyRow(long reservationCount, UUID transactionId) {
        return new PointAccountHistoryRow(
                memberId, 0, 0, 0, 0, "ACTIVE", 0, null, 0, 0, reservationCount, 0,
                transactionId,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }
}
