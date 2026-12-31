package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointMutationTest {
    private static final UUID MEMBER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID FIRST_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant EXPIRED = Instant.parse("2028-01-01T15:00:00Z");

    @Test
    @DisplayName("追記された差分だけで残高・予約額・原資・負残債を再構成できる")
    void reconstructsLedger() {
        // Given
        PointMutation earned = PointAccount.empty(MEMBER_ID).earn(100, NOW);
        PointMutation held = earned.account().reserve(FIRST_ID, "first", UUID.randomUUID(), UUID.randomUUID(),
                80, true, NOW);
        PointMutation revoked = held.account().revoke(50, NOW);
        PointMutation nextEpoch = revoked.account().earn(40, EXPIRED);
        PointMutation released = nextEpoch.account().releaseCompensation(FIRST_ID, EXPIRED);

        // When
        List<PointLedgerDelta> ledger = List.of(earned, held, revoked, nextEpoch, released).stream()
                .flatMap(mutation -> mutation.ledger().stream()).toList();
        long balance = ledger.stream().mapToLong(PointLedgerDelta::balanceDelta).sum();
        long reserved = ledger.stream().mapToLong(PointLedgerDelta::reservedDelta).sum();
        long principal = ledger.stream().mapToLong(PointLedgerDelta::availablePrincipalDelta).sum();
        long debt = ledger.stream().mapToLong(PointLedgerDelta::realizedDebtDelta).sum();
        long protectedPrincipal = ledger.stream().flatMap(delta -> delta.principalChanges().stream())
                .mapToLong(PointLedgerDelta.PrincipalChange::principalDelta).sum();

        // Then
        Assertions.assertThat(balance).isEqualTo(released.account().balance());
        Assertions.assertThat(reserved).isEqualTo(released.account().reserved());
        Assertions.assertThat(principal).isEqualTo(released.account().availablePrincipal());
        Assertions.assertThat(debt).isEqualTo(released.account().realizedDebt());
        Assertions.assertThat(protectedPrincipal).isZero();
        Assertions.assertThat(balance).isEqualTo(40);
    }

    @Test
    @DisplayName("台帳の偽造差分・欠落・返還失効ペアの不完全記録を拒否する")
    void rejectsInconsistentMutationLedger() {
        // Given
        PointAccount empty = PointAccount.empty(MEMBER_ID);
        PointMutation earned = empty.earn(10, NOW);
        PointAccount expired = earned.account().expire(EXPIRED).account();
        PointMutation closedReturn = expired.returnPoints(5, 1, EXPIRED);
        PointMutation held = earned.account().reserve(FIRST_ID, "first", UUID.randomUUID(), UUID.randomUUID(),
                5, true, NOW);
        PointLedgerDelta invalidPrincipal = new PointLedgerDelta(PointTransactionKind.RESERVE, 0, 5, -5, 0,
                10, 5, 1L, NOW, List.of(new PointLedgerDelta.PrincipalChange(FIRST_ID, 4, 4)));
        PointLedgerDelta wrongKind = new PointLedgerDelta(PointTransactionKind.REVOKE, 10, 0, 10, 0,
                10, 0, 1L, NOW, List.of());
        PointLedgerDelta fabricatedRevocation = new PointLedgerDelta(PointTransactionKind.REVOKE, -5, 0, -5, 0,
                5, 0, 1L, NOW, List.of());
        PointLedgerDelta fabricatedEarn = new PointLedgerDelta(PointTransactionKind.EARN, 5, 0, 5, 0,
                10, 0, 1L, NOW, List.of());

        // When・Then
        Assertions.assertThatThrownBy(() -> new PointMutation(empty, earned.account(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(empty, earned.account(), List.of(wrongKind)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(empty, earned.account(),
                List.of(earned.ledger().getFirst(), fabricatedRevocation, fabricatedEarn)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(earned.account(), held.account(), List.of(invalidPrincipal)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(expired, closedReturn.account(),
                List.of(closedReturn.ledger().getFirst()))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(new PointMutation(expired, closedReturn.account(), closedReturn.ledger()).account())
                .isSameAs(closedReturn.account());
    }
}
