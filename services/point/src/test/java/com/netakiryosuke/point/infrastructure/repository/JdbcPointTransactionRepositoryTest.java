package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointTransaction;
import com.netakiryosuke.point.infrastructure.dao.PointTransactionDao;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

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

    @Test
    @DisplayName("日付範囲・種別・ページを正確に渡し履歴と総件数を返す")
    void searchesExactBoundariesAndPreservesTotal() {
        // Given
        UUID id = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        Instant from = Instant.parse("2027-01-01T00:00:00.000000001Z");
        Instant to = Instant.parse("2027-01-01T00:00:01.000000001Z");
        PointTransactionDao.PointTransactionRow row = new PointTransactionDao.PointTransactionRow(id, memberId, "EARN",
                100, 0, 100, 0, 100, 0, 1L, OffsetDateTime.parse("2027-01-01T00:00:00.5Z"),
                id, 1, "actor", "earn");
        Mockito.when(pointTransactionDao.selectByMemberIdAndOccurredAtAndKind(memberId,
                OffsetDateTime.parse("2027-01-01T00:00:00.000001Z"),
                OffsetDateTime.parse("2027-01-01T00:00:01.000001Z"), "EARN", 2L, 2))
                .thenReturn(new PointTransactionDao.PointTransactionPage(List.of(row), 3));
        // When
        Page<PointTransaction> result = repository.findByMemberIdAndOccurredAtAndKind(memberId,
                from, to, PointTransactionKind.EARN, PageRequest.of(1, 2));
        // Then
        Assertions.assertThat(result.getContent()).extracting(PointTransaction::id).containsExactly(id);
        Assertions.assertThat(result.getTotalElements()).isEqualTo(3);
        Assertions.assertThat(result.getNumber()).isEqualTo(1);
    }

    @Test
    @DisplayName("非ページング・サイズ超過・任意ソート・逆転期間・会員未指定はDBアクセス前に拒否する")
    void rejectsInvalidCriteriaBeforeDatabaseAccess() {
        // Given
        UUID memberId = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        // When・Then
        for (Pageable pageable : List.of(Pageable.unpaged(), PageRequest.of(0, 101),
                PageRequest.of(0, 20, Sort.by("id")))) {
            Assertions.assertThatThrownBy(() -> repository.findByMemberIdAndOccurredAtAndKind(memberId,
                    null, null, null, pageable)).isInstanceOf(IllegalArgumentException.class);
        }
        Assertions.assertThatThrownBy(() -> repository.findByMemberIdAndOccurredAtAndKind(memberId,
                now.plusSeconds(1), now, null, PageRequest.of(0, 20))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> repository.findByMemberIdAndOccurredAtAndKind(null,
                null, null, null, PageRequest.of(0, 20))).isInstanceOf(IllegalArgumentException.class);
        Mockito.verifyNoInteractions(pointTransactionDao);
    }
}
