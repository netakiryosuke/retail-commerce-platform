package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointMutation;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.entity.PointTransaction;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import com.netakiryosuke.point.infrastructure.dao.PointTransactionDao;
import com.netakiryosuke.point.support.PointPersistenceFixture;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

@EnabledIfEnvironmentVariable(named = "POINT_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcPointTransactionRepositoryIntegrationTest {
    @Test
    @DisplayName("同一業務の履歴先頭UUIDを後続行にも返し、現在残高に置換しない")
    void restoresHistoricalTransactionAndOperationReference() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        JdbcPointTransactionRepository repository = new JdbcPointTransactionRepository(new PointTransactionDao(fixture.jdbcClient));
        UUID memberId = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00.123456Z");
        Instant expired = now.plusSeconds(367L * 86400);
        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            PointMutationRecord earned = record(PointAccount.empty(memberId).earn(100, now), now,
                    List.of(UUID.fromString("0195f8ab-1234-7000-8000-000000000031")));
            fixture.mutationRepository.save(earned);
            PointMutationRecord renewed = record(earned.mutation().account().earn(50, expired), expired,
                    List.of(UUID.fromString("0195f8ab-1234-7000-8000-000000000032"),
                            UUID.fromString("0195f8ab-1234-7000-8000-000000000033")));
            fixture.mutationRepository.save(renewed);
            UUID first = renewed.transactionIds().getFirst();
            UUID last = renewed.transactionIds().getLast();

            PointTransaction expire = repository.findById(first).orElseThrow();
            PointTransaction earn = repository.findById(last).orElseThrow();
            Assertions.assertThat(repository.findByMemberIdAndId(memberId, last)).contains(earn);
            Assertions.assertThat(repository.findByMemberIdAndId(UUID.randomUUID(), last)).isEmpty();

            Assertions.assertThat(expire.kind()).isEqualTo(PointTransactionKind.EXPIRE);
            Assertions.assertThat(expire.resultingBalance()).isZero();
            Assertions.assertThat(expire.balanceDelta()).isEqualTo(-100);
            Assertions.assertThat(expire.operationRef()).isEqualTo(first);
            Assertions.assertThat(earn.kind()).isEqualTo(PointTransactionKind.EARN);
            Assertions.assertThat(earn.memberId()).isEqualTo(memberId);
            Assertions.assertThat(earn.sequence()).isEqualTo(2);
            Assertions.assertThat(earn.operationRef()).isEqualTo(first);
            Assertions.assertThat(earn.resultingBalance()).isEqualTo(50);
            Assertions.assertThat(earn.availablePrincipalDelta()).isEqualTo(50);
            Assertions.assertThat(earn.epoch()).isEqualTo(2L);
            Assertions.assertThat(earn.occurredAt()).isEqualTo(expired);
            Assertions.assertThat(earn.actorRef()).isEqualTo("actor");
            Assertions.assertThat(earn.reasonCode()).isEqualTo("reason");
            Assertions.assertThat(repository.findById(UUID.randomUUID())).isEmpty();
            UUID otherMemberId = UUID.randomUUID();
            fixture.mutationRepository.save(record(PointAccount.empty(otherMemberId).earn(200, expired), expired,
                    List.of(UUID.fromString("0195f8ab-1234-7000-8000-000000000034"))));
            Page<PointTransaction> all = repository.findByMemberIdAndOccurredAtAndKind(memberId,
                    null, null, null, PageRequest.of(0, 2));
            Assertions.assertThat(all.getContent()).extracting(PointTransaction::id).containsExactly(last, first);
            Assertions.assertThat(all.getTotalElements()).isEqualTo(3);
            Page<PointTransaction> filtered = repository.findByMemberIdAndOccurredAtAndKind(memberId,
                    expired, expired.plusNanos(1), PointTransactionKind.EARN, PageRequest.of(0, 1));
            Assertions.assertThat(filtered.getContent()).extracting(PointTransaction::id).containsExactly(last);
            Assertions.assertThat(filtered.getContent().getFirst().operationRef()).isEqualTo(first);
            Assertions.assertThat(filtered.getTotalElements()).isEqualTo(1);
            Page<PointTransaction> beyondEnd = repository.findByMemberIdAndOccurredAtAndKind(memberId,
                    null, null, null, PageRequest.of(10, 2));
            Assertions.assertThat(beyondEnd.getContent()).isEmpty();
            Assertions.assertThat(beyondEnd.getTotalElements()).isEqualTo(3);
            Assertions.assertThat(repository.findByMemberIdAndOccurredAtAndKind(memberId,
                    expired.plusNanos(1), null, null, PageRequest.of(0, 20))).isEmpty();
            Assertions.assertThat(repository.findByMemberIdAndOccurredAtAndKind(memberId,
                    null, expired, null, PageRequest.of(0, 20)).getContent())
                    .extracting(PointTransaction::id).containsExactly(earned.transactionIds().getFirst());
            fixture.jdbcClient.sql("DELETE FROM point.point_transactions WHERE id = :id")
                    .param("id", first).update();
            Assertions.assertThatThrownBy(() -> repository.findById(last))
                    .isInstanceOf(IllegalStateException.class).hasMessage("Stored point transaction is invalid");
            Assertions.assertThatThrownBy(() -> repository.findByMemberIdAndOccurredAtAndKind(memberId,
                    expired, null, PointTransactionKind.EARN, PageRequest.of(10, 1)))
                    .isInstanceOf(IllegalStateException.class).hasMessage("Stored point transaction is invalid");
            status.setRollbackOnly();
        });
    }

    private static PointMutationRecord record(PointMutation mutation, Instant now, List<UUID> transactionIds) {
        return new PointMutationRecord(mutation, UUID.randomUUID().toString(), PointOperationKind.ORDER_SHIPPED,
                UUID.randomUUID().toString(), UUID.randomUUID(), 2L, "a".repeat(64), "result",
                "actor", "reason", now, transactionIds);
    }
}
