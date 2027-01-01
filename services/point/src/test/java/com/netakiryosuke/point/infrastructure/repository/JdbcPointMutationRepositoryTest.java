package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.infrastructure.dao.PointMutationDao;
import com.netakiryosuke.point.support.PointMutationTestData;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class JdbcPointMutationRepositoryTest {
    private final PointMutationDao pointMutationDao = Mockito.mock(PointMutationDao.class);
    private final PointAccountRepository accountRepository = Mockito.mock(PointAccountRepository.class);
    private final JdbcPointMutationRepository repository =
            new JdbcPointMutationRepository(pointMutationDao, accountRepository);
    private final UUID memberId = UUID.randomUUID();

    @Test
    @DisplayName("初回付与の操作・期限・履歴を順に保存し期待版で口座を更新する")
    void insertsFirstEarn() {
        // Given
        PointMutationRecord record = PointMutationTestData.earned(PointAccount.empty(memberId));
        Mockito.when(accountRepository.findByIdForUpdate(memberId)).thenReturn(Optional.empty());
        Mockito.when(accountRepository.findById(memberId)).thenReturn(Optional.of(record.mutation().account()));
        // When
        repository.save(record);
        // Then
        InOrder inOrder = Mockito.inOrder(accountRepository, pointMutationDao);
        inOrder.verify(accountRepository).findByIdForUpdate(memberId);
        inOrder.verify(pointMutationDao).insertAccount(record.mutation().before());
        inOrder.verify(pointMutationDao).insertOperation(record);
        inOrder.verify(pointMutationDao).insertPeriod(memberId, record.mutation().account().validityPeriods().getFirst());
        inOrder.verify(pointMutationDao).insertTransaction(record, 0);
        inOrder.verify(pointMutationDao).updateAccount(record.mutation().account(), 0L);
        inOrder.verify(accountRepository).findById(memberId);
    }

    @Test
    @DisplayName("期限世代が変わらない当日付与は期限行を更新しない")
    void unchangedPeriodIsNotWritten() {
        // Given
        PointAccount before = PointAccount.empty(memberId).earn(10, PointMutationTestData.NOW).account();
        PointMutationRecord record = PointMutationTestData.earned(before);
        Mockito.when(accountRepository.findByIdForUpdate(memberId)).thenReturn(Optional.of(before));
        Mockito.when(accountRepository.findById(memberId)).thenReturn(Optional.of(record.mutation().account()));
        // When
        repository.save(record);
        // Then
        Mockito.verify(pointMutationDao, Mockito.never()).insertPeriod(Mockito.any(), Mockito.any());
        Mockito.verify(pointMutationDao, Mockito.never()).updatePeriod(Mockito.any(), Mockito.any());
        Mockito.verify(pointMutationDao).updateAccount(record.mutation().account(), before.version());
    }

    @Test
    @DisplayName("口座スナップショットが異なれば書込み前に拒否する")
    void rejectsStaleAccount() {
        // Given
        PointMutationRecord record = PointMutationTestData.earned(PointAccount.empty(memberId));
        PointAccount current = PointAccount.empty(memberId).earn(5, PointMutationTestData.NOW).account();
        Mockito.when(accountRepository.findByIdForUpdate(memberId)).thenReturn(Optional.of(current));
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(record))
                .isInstanceOf(IllegalStateException.class).hasMessage("Point account snapshot conflict");
        Mockito.verifyNoInteractions(pointMutationDao);
    }

    @Test
    @DisplayName("口座挿入が一行でなければ後続書込みを行わない")
    void rejectsUnexpectedRowCount() {
        // Given
        PointMutationRecord record = PointMutationTestData.earned(PointAccount.empty(memberId));
        Mockito.when(accountRepository.findByIdForUpdate(memberId)).thenReturn(Optional.empty());
        Mockito.doThrow(new IllegalStateException("Unexpected point persistence row count"))
                .when(pointMutationDao).insertAccount(record.mutation().before());
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(record))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected point persistence row count");
        Mockito.verify(pointMutationDao).insertAccount(record.mutation().before());
        Mockito.verifyNoMoreInteractions(pointMutationDao);
    }

}
