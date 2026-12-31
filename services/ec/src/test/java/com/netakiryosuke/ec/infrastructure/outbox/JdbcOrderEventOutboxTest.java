package com.netakiryosuke.ec.infrastructure.outbox;

import com.netakiryosuke.ec.application.outbox.OrderEvent;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JdbcOrderEventOutboxTest {
    @Test
    @DisplayName("業務TX外ではDBへ接続せずOutbox書込を拒絶する")
    void appendOutsideTransaction() {
        // Given
        DataSource dataSource = Mockito.mock(DataSource.class);
        JdbcOrderEventOutbox orderEventOutbox = new JdbcOrderEventOutbox(dataSource);
        UUID eventId = UUID.fromString("018f0000-0000-7000-8000-000000000001");
        UUID orderId = UUID.fromString("018f0000-0000-7000-8000-000000000002");
        UUID memberId = UUID.fromString("018f0000-0000-7000-8000-000000000003");
        OrderEvent event = new OrderEvent(eventId, orderId, memberId, 1, Instant.EPOCH,
                "correlation", new OrderEvent.Accepted(orderId, null, 0));
        // When / Then
        Assertions.assertThatThrownBy(() -> orderEventOutbox.append(event)).isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(dataSource);
    }
}
