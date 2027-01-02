package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointTransaction;
import com.netakiryosuke.point.infrastructure.dao.PointTransactionDao;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JdbcPointTransactionRepositoryTest {
    private final PointTransactionDao pointTransactionDao = Mockito.mock(PointTransactionDao.class);
    private final JdbcPointTransactionRepository repository = new JdbcPointTransactionRepository(pointTransactionDao);

    @Test
    @DisplayName("対象履歴がない場合は空を返す")
    void returnsEmptyForMissingTransaction() {
        // Given
        UUID id = UUID.randomUUID();
        Mockito.when(pointTransactionDao.selectById(id)).thenReturn(Optional.empty());
        // When
        Optional<PointTransaction> result = repository.findById(id);
        // Then
        Assertions.assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("先頭行欠損は対象なしと区別して内部整合性障害にする")
    void rejectsMissingOperationReference() {
        // Given
        UUID id = UUID.randomUUID();
        PointTransactionDao.PointTransactionRow row = new PointTransactionDao.PointTransactionRow(id, UUID.randomUUID(), "EARN",
                100, 0, 100, 0, 100, 0, 1L, OffsetDateTime.parse("2027-01-01T00:00:00Z"),
                null, 2, "actor", "earn");
        Mockito.when(pointTransactionDao.selectById(id)).thenReturn(Optional.of(row));
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findById(id))
                .isInstanceOf(IllegalStateException.class).hasMessage("Stored point transaction is invalid");
    }
}
