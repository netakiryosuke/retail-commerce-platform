package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.OrderEventProgressState;
import com.netakiryosuke.core.domain.valueobject.OrderEventType;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderEventProgressTest {
    private final UUID orderId = UUID.randomUUID();
    private final Instant startedAt = Instant.EPOCH;

    @Test
    @DisplayName("注文成立から出荷と複数返品を因果順に進め、出荷済み状態を維持する")
    void advancesShipmentAndReturns() {
        // Given
        OrderEventProgress initial = OrderEventProgress.start(orderId, startedAt);
        // When
        OrderEventProgress accepted = initial.advance(event(1, OrderEventType.ORDER_ACCEPTED));
        OrderEventProgress shipped = accepted.advance(event(2, OrderEventType.ORDER_SHIPPED));
        OrderEventProgress returned = shipped.advance(event(3, OrderEventType.RETURN_REFUNDED));
        OrderEventProgress again = returned.advance(event(4, OrderEventType.RETURN_REFUNDED));
        // Then
        Assertions.assertThat(initial.lastSequence()).isZero();
        Assertions.assertThat(accepted.state()).isEqualTo(OrderEventProgressState.ACCEPTED);
        Assertions.assertThat(shipped.state()).isEqualTo(OrderEventProgressState.SHIPPED);
        Assertions.assertThat(again).isEqualTo(new OrderEventProgress(orderId, 4,
                OrderEventProgressState.SHIPPED, startedAt.plusSeconds(4)));
    }

    @Test
    @DisplayName("注文成立後の取消は終端状態で、取消後の出荷を拒否する")
    void rejectsShipmentAfterCancellation() {
        // Given
        OrderEventProgress accepted = OrderEventProgress.start(orderId, startedAt)
                .advance(event(1, OrderEventType.ORDER_ACCEPTED));
        // When
        OrderEventProgress cancelled = accepted.advance(event(2, OrderEventType.ORDER_CANCELLED));
        // Then
        Assertions.assertThat(cancelled.state()).isEqualTo(OrderEventProgressState.CANCELLED);
        Assertions.assertThatThrownBy(() -> cancelled.advance(event(3, OrderEventType.ORDER_SHIPPED)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("欠番、旧sequence、出荷前返品、二重出荷、異なる注文を拒否する")
    void rejectsOutOfOrderOrInconsistentEvents() {
        // Given
        OrderEventProgress initial = OrderEventProgress.start(orderId, startedAt);
        OrderEventProgress accepted = initial.advance(event(1, OrderEventType.ORDER_ACCEPTED));
        OrderEventProgress shipped = accepted.advance(event(2, OrderEventType.ORDER_SHIPPED));
        InboundEvent foreign = new InboundEvent(UUID.randomUUID(), UUID.randomUUID(), 2, new BusinessKey("foreign"),
                new PayloadHash(new byte[32]), OrderEventType.ORDER_SHIPPED, startedAt);
        // When・Then
        Assertions.assertThatThrownBy(() -> initial.advance(event(2, OrderEventType.ORDER_SHIPPED)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> initial.advance(event(1, OrderEventType.ORDER_SHIPPED)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> accepted.advance(event(1, OrderEventType.ORDER_ACCEPTED)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> accepted.advance(event(2, OrderEventType.RETURN_REFUNDED)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> shipped.advance(event(3, OrderEventType.ORDER_SHIPPED)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> shipped.advance(event(3, OrderEventType.ORDER_CANCELLED)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> accepted.advance(foreign))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("復元時も状態とsequenceの整合を保ち、上限を超える進捗を作らない")
    void validatesRestoredProgress() {
        // Given
        OrderEventProgress maximum = new OrderEventProgress(orderId, SalesNumbers.MAX,
                OrderEventProgressState.SHIPPED, startedAt);
        // When・Then
        Assertions.assertThatThrownBy(() -> new OrderEventProgress(orderId, -1, OrderEventProgressState.INITIAL, startedAt))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new OrderEventProgress(orderId, 1, OrderEventProgressState.INITIAL, startedAt))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new OrderEventProgress(orderId, 2, OrderEventProgressState.ACCEPTED, startedAt))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new OrderEventProgress(orderId, 3, OrderEventProgressState.CANCELLED, startedAt))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new OrderEventProgress(orderId, 1, OrderEventProgressState.SHIPPED, startedAt))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> maximum.advance(event(SalesNumbers.MAX, OrderEventType.RETURN_REFUNDED)))
                .isInstanceOf(ArithmeticException.class);
    }

    private InboundEvent event(long sequence, OrderEventType type) {
        return new InboundEvent(UUID.randomUUID(), orderId, sequence, new BusinessKey("event-" + sequence),
                new PayloadHash(new byte[32]), type, startedAt.plusSeconds(sequence));
    }
}
