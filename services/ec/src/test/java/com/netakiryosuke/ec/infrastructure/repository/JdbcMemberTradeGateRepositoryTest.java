package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.MemberTradeGate;
import com.netakiryosuke.ec.domain.valueobject.MemberTradeGateState;
import com.netakiryosuke.ec.infrastructure.dao.MemberTradeGateDao;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class JdbcMemberTradeGateRepositoryTest {
    private final UUID memberId = UUID.randomUUID();
    private final MemberTradeGateDao memberTradeGateDao = Mockito.mock(MemberTradeGateDao.class);
    private final JdbcMemberTradeGateRepository repository = new JdbcMemberTradeGateRepository(memberTradeGateDao);

    @Test
    @DisplayName("通常照会はトランザクションを要求しない")
    void ordinaryRead() {
        // Given
        MemberTradeGate gate = new MemberTradeGate(memberId, MemberTradeGateState.CLOSED, null, 2);
        Mockito.when(memberTradeGateDao.selectById(memberId)).thenReturn(Optional.of(gate));

        // When
        Optional<MemberTradeGate> actual = repository.findById(memberId);

        // Then
        Assertions.assertThat(actual).contains(gate);
        Mockito.verify(memberTradeGateDao).selectById(memberId);
    }

    @Test
    @DisplayName("トランザクション外での排他照会を拒否する")
    void rejectsLockOutsideTransaction() {
        // Given
        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> repository.findByIdForUpdate(memberId));
        Mockito.verifyNoInteractions(memberTradeGateDao);
    }

    @Test
    @DisplayName("読取り専用トランザクション内での排他照会を拒否する")
    void rejectsLockInReadOnlyTransaction() {
        // Given
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        try {
            // When・Then
            Assertions.assertThatIllegalStateException().isThrownBy(() -> repository.findByIdForUpdate(memberId));
            Mockito.verifyNoInteractions(memberTradeGateDao);
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    @Test
    @DisplayName("書込みトランザクション内で対象会員の排他照会を行う")
    void locksInWriteTransaction() {
        // Given
        MemberTradeGate gate = new MemberTradeGate(memberId, MemberTradeGateState.ACTIVE, null, 0);
        Mockito.when(memberTradeGateDao.selectByIdForUpdate(memberId)).thenReturn(Optional.of(gate));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            // When
            Optional<MemberTradeGate> actual = repository.findByIdForUpdate(memberId);

            // Then
            Assertions.assertThat(actual).contains(gate);
            Mockito.verify(memberTradeGateDao).selectByIdForUpdate(memberId);
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }
}
