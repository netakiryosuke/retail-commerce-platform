package com.netakiryosuke.ec.infrastructure.outbox;

import com.netakiryosuke.ec.domain.event.OrderEvent;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcOrderEventRepositoryTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec orderStatement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcClient.StatementSpec conflictStatement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcClient.StatementSpec insertStatement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcOrderEventRepository orderEventRepository = new JdbcOrderEventRepository(jdbcClient);
    private final UUID eventId = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private final UUID orderId = UUID.fromString("018f0000-0000-7000-8000-000000000002");
    private final UUID memberId = UUID.fromString("018f0000-0000-7000-8000-000000000003");
    private final OrderEvent accepted = new OrderEvent(eventId, orderId, memberId, 1, Instant.EPOCH,
            "correlation", new OrderEvent.Accepted(orderId, null, 0));

    @Test
    @DisplayName("元注文の排他と競合照会の後、型付きイベントを束縛して一行挿入する")
    void savesEvent() throws SQLException {
        // Given
        mockOrder(Optional.of(memberId));
        mockExistingEvents(0, 0);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO ec.outbox_events"))).thenReturn(insertStatement);
        Mockito.when(insertStatement.update()).thenReturn(1);
        String expectedPayload = new OrderEventJsonEncoder().encode(accepted);

        // When
        OrderEvent result = orderEventRepository.save(accepted);

        // Then
        Assertions.assertThat(result).isEqualTo(accepted);
        InOrder sqlOrder = Mockito.inOrder(jdbcClient);
        sqlOrder.verify(jdbcClient).sql(Mockito.contains("FOR UPDATE"));
        sqlOrder.verify(jdbcClient).sql(Mockito.contains("AS conflicts"));
        sqlOrder.verify(jdbcClient).sql(Mockito.contains("INSERT INTO ec.outbox_events"));
        Mockito.verify(orderStatement).param("orderId", orderId);
        Mockito.verify(conflictStatement).param("eventId", eventId);
        Mockito.verify(conflictStatement).param("orderId", orderId);
        Mockito.verify(conflictStatement).param("orderSequence", 1L);
        Mockito.verify(conflictStatement).param("businessKey", accepted.businessKey());
        Mockito.verify(conflictStatement).param("payload", expectedPayload);
        Mockito.verify(insertStatement).param("eventId", eventId);
        Mockito.verify(insertStatement).param("orderId", orderId);
        Mockito.verify(insertStatement).param("orderSequence", 1L);
        Mockito.verify(insertStatement).param("businessKey", accepted.businessKey());
        Mockito.verify(insertStatement).param("eventType", accepted.eventType());
        Mockito.verify(insertStatement).param("originalShipmentId", null, Types.VARCHAR);
        Mockito.verify(insertStatement).param("payload", expectedPayload);
        Mockito.verify(insertStatement).update();
    }

    @Test
    @DisplayName("完全同一の既存イベントは元イベントを返して再挿入しない")
    void identicalEventIsNoOp() throws SQLException {
        // Given
        mockOrder(Optional.of(memberId));
        mockExistingEvents(1, 1);

        // When
        OrderEvent result = orderEventRepository.save(accepted);

        // Then
        Assertions.assertThat(result).isEqualTo(accepted);
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("INSERT INTO ec.outbox_events"));
        Mockito.verifyNoInteractions(insertStatement);
    }

    @Test
    @DisplayName("イベントID等が競合して既存内容が異なる場合は追記しない")
    void conflictsCannotAppend() throws SQLException {
        // Given
        mockOrder(Optional.of(memberId));
        mockExistingEvents(1, 0);

        // When
        Throwable failure = Assertions.catchThrowable(() -> orderEventRepository.save(accepted));

        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class)
                .hasMessage("Outboxの業務キー・イベントID・順序の不整合");
        Mockito.verifyNoInteractions(insertStatement);
    }

    @Test
    @DisplayName("複数の競合行がある場合は同一内容の行があっても追記しない")
    void multipleConflictsCannotAppend() throws SQLException {
        // Given
        mockOrder(Optional.of(memberId));
        mockExistingEvents(2, 1);

        // When
        Throwable failure = Assertions.catchThrowable(() -> orderEventRepository.save(accepted));

        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(insertStatement);
    }

    @Test
    @DisplayName("元注文が存在しない場合は競合照会・挿入を行わない")
    void missingOrderCannotAppend() {
        // Given
        mockOrder(Optional.empty());

        // When
        Throwable failure = Assertions.catchThrowable(() -> orderEventRepository.save(accepted));

        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class)
                .hasMessage("元注文が存在しません");
        Mockito.verifyNoInteractions(conflictStatement, insertStatement);
    }

    @Test
    @DisplayName("元注文の会員が一致しなければ追記しない")
    void mismatchedMemberCannotAppend() {
        // Given
        mockOrder(Optional.of(UUID.randomUUID()));

        // When
        Throwable failure = Assertions.catchThrowable(() -> orderEventRepository.save(accepted));

        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class)
                .hasMessage("元注文と会員参照が不一致です");
        Mockito.verifyNoInteractions(conflictStatement, insertStatement);
    }

    @Test
    @DisplayName("注文順序や元出荷を満たさず挿入行がない場合は失敗する")
    void zeroInsertedRowsIsFailure() throws SQLException {
        // Given
        mockOrder(Optional.of(memberId));
        mockExistingEvents(0, 0);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO ec.outbox_events"))).thenReturn(insertStatement);
        Mockito.when(insertStatement.update()).thenReturn(0);

        // When
        Throwable failure = Assertions.catchThrowable(() -> orderEventRepository.save(accepted));

        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class)
                .hasMessage("Outboxイベントの注文順序が連続していません");
    }

    @Test
    @DisplayName("返品イベントは元出荷IDを束縛する")
    void refundBindsOriginalShipment() throws SQLException {
        // Given
        UUID shipmentId = UUID.randomUUID();
        UUID returnId = UUID.randomUUID();
        OrderEvent.Amounts amounts = new OrderEvent.Amounts(100, 0, 100, 10, 90);
        OrderEvent.RefundLine line = new OrderEvent.RefundLine(UUID.randomUUID(), OrderEvent.LineType.PRODUCT,
                1, 1, amounts, 1000, 0, 1);
        OrderEvent refunded = new OrderEvent(eventId, orderId, memberId, 3, Instant.EPOCH,
                "correlation", new OrderEvent.Refunded(returnId, shipmentId, amounts, 0, 1, List.of(line)));
        mockOrder(Optional.of(memberId));
        mockExistingEvents(0, 0);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO ec.outbox_events"))).thenReturn(insertStatement);
        Mockito.when(insertStatement.update()).thenReturn(1);

        // When
        OrderEvent result = orderEventRepository.save(refunded);

        // Then
        Assertions.assertThat(result).isEqualTo(refunded);
        Mockito.verify(insertStatement).param("originalShipmentId", shipmentId.toString(), Types.VARCHAR);
        Mockito.verify(insertStatement).param("eventType", refunded.eventType());
        Mockito.verify(insertStatement).param("businessKey", refunded.businessKey());
    }

    @Test
    @DisplayName("DB例外の生イベントを外部例外へ引き継がず失敗する")
    void dbFailureDoesNotExposePayload() throws SQLException {
        // Given
        mockOrder(Optional.of(memberId));
        mockExistingEvents(0, 0);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO ec.outbox_events"))).thenReturn(insertStatement);
        Mockito.when(insertStatement.update()).thenThrow(new DataIntegrityViolationException("raw-payload"));

        // When
        Throwable failure = Assertions.catchThrowable(() -> orderEventRepository.save(accepted));

        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class)
                .hasMessage("Outboxの永続化に失敗しました").hasNoCause();
    }

    private void mockOrder(Optional<UUID> foundMemberId) {
        JdbcClient.MappedQuerySpec<UUID> orderQuery = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.contains("FOR UPDATE"))).thenReturn(orderStatement);
        Mockito.when(orderStatement.query(UUID.class)).thenReturn(orderQuery);
        Mockito.when(orderQuery.optional()).thenReturn(foundMemberId);
    }

    private void mockExistingEvents(long conflicts, long identical) throws SQLException {
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getLong("conflicts")).thenReturn(conflicts);
        Mockito.when(resultSet.getLong("identical")).thenReturn(identical);
        JdbcClient.MappedQuerySpec<Object> conflictQuery = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.contains("AS conflicts"))).thenReturn(conflictStatement);
        Mockito.when(conflictStatement.query(Mockito.<RowMapper<Object>>any())).thenAnswer(invocation -> {
            RowMapper<Object> mapper = invocation.getArgument(0);
            Object mapped = mapper.mapRow(resultSet, 0);
            Mockito.when(conflictQuery.single()).thenReturn(mapped);
            return conflictQuery;
        });
    }
}
