package com.netakiryosuke.ec.infrastructure.dao;

import com.netakiryosuke.ec.infrastructure.dao.OutboxDeliveryDao.ClaimedOutboxEvent;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class OutboxDeliveryDaoTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final OutboxDeliveryDao outboxDeliveryDao = new OutboxDeliveryDao(jdbcClient);
    private final ClaimedOutboxEvent event = new ClaimedOutboxEvent(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), 1, "{\"fixture\":true}");

    @Test
    @DisplayName("処理権取得結果の識別子、試行回数と保存JSONをそのまま復元する")
    void claimMapsStoredEvent() throws Exception {
        // Given
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getObject("event_id", UUID.class)).thenReturn(event.eventId());
        Mockito.when(resultSet.getObject("order_id", UUID.class)).thenReturn(event.orderId());
        Mockito.when(resultSet.getObject("lease_id", UUID.class)).thenReturn(event.leaseId());
        Mockito.when(resultSet.getInt("attempt_count")).thenReturn(event.attemptCount());
        Mockito.when(resultSet.getString("wire_payload")).thenReturn(event.payload());
        JdbcClient.MappedQuerySpec<ClaimedOutboxEvent> claimQuery = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<ClaimedOutboxEvent>>any())).thenAnswer(invocation -> {
            RowMapper<ClaimedOutboxEvent> mapper = invocation.getArgument(0);
            ClaimedOutboxEvent mapped = mapper.mapRow(resultSet, 0);
            Mockito.when(claimQuery.optional()).thenReturn(Optional.of(mapped));
            return claimQuery;
        });

        // When
        Optional<ClaimedOutboxEvent> result = outboxDeliveryDao.claim();

        // Then
        Assertions.assertThat(result).contains(event);
        Mockito.verify(statement).param(Mockito.eq("leaseId"), Mockito.any(UUID.class));
        Mockito.verify(jdbcClient).sql(Mockito.contains("FOR UPDATE OF current_event SKIP LOCKED"));
    }

    @Test
    @DisplayName("処理可能イベントがなければ空の結果を返す")
    void claimWithoutEvent() {
        // Given
        JdbcClient.MappedQuerySpec<ClaimedOutboxEvent> claimQuery = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<ClaimedOutboxEvent>>any())).thenReturn(claimQuery);
        Mockito.when(claimQuery.optional()).thenReturn(Optional.empty());

        // When
        Optional<ClaimedOutboxEvent> result = outboxDeliveryDao.claim();

        // Then
        Assertions.assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("イベントIDと処理権IDを束縛し一行更新だけを送信済みとする")
    void acknowledgeUpdatedRow() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);

        // When
        boolean acknowledged = outboxDeliveryDao.acknowledge(event);

        // Then
        Assertions.assertThat(acknowledged).isTrue();
        Mockito.verify(statement).param("eventId", event.eventId());
        Mockito.verify(statement).param("leaseId", event.leaseId());
        Mockito.verify(statement).update();
        Mockito.verify(jdbcClient).sql(Mockito.contains("SET state = 'SENT'"));
    }

    @Test
    @DisplayName("処理権失効で更新できなければ送信済みとはしない")
    void acknowledgeWithoutUpdatedRow() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);

        // When
        boolean acknowledged = outboxDeliveryDao.acknowledge(event);

        // Then
        Assertions.assertThat(acknowledged).isFalse();
    }

    @Test
    @DisplayName("再試行時は処理権IDと指数バックオフを束縛し一行更新で成功する")
    void retryUpdatedRow() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);

        // When
        boolean retried = outboxDeliveryDao.retry(event);

        // Then
        Assertions.assertThat(retried).isTrue();
        Mockito.verify(statement).param("delaySeconds", 8);
        Mockito.verify(statement).param("eventId", event.eventId());
        Mockito.verify(statement).param("leaseId", event.leaseId());
        Mockito.verify(statement).update();
        Mockito.verify(jdbcClient).sql(Mockito.contains("SET state = 'PENDING'"));
    }

    @Test
    @DisplayName("再試行間隔は上限を超えず処理権失効の更新零件は失敗する")
    void retryCapAndLostLease() {
        // Given
        ClaimedOutboxEvent repeated = new ClaimedOutboxEvent(event.eventId(), event.orderId(), event.leaseId(),
                10, event.payload());
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);

        // When
        boolean retried = outboxDeliveryDao.retry(repeated);

        // Then
        Assertions.assertThat(retried).isFalse();
        Mockito.verify(statement).param("delaySeconds", 256);
        Mockito.verify(statement).param("eventId", event.eventId());
        Mockito.verify(statement).param("leaseId", event.leaseId());
    }

    @Test
    @DisplayName("未送信件数と最古イベント時刻を集計結果から復元する")
    void mapsBacklog() throws Exception {
        // Given
        OffsetDateTime oldest = OffsetDateTime.parse("2026-12-30T10:00:00Z");
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getLong("unsent_count")).thenReturn(3L);
        Mockito.when(resultSet.getObject("oldest_occurred_at", OffsetDateTime.class)).thenReturn(oldest);
        JdbcClient.MappedQuerySpec<OutboxDeliveryDao.Backlog> backlogQuery = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<OutboxDeliveryDao.Backlog>>any())).thenAnswer(invocation -> {
            RowMapper<OutboxDeliveryDao.Backlog> mapper = invocation.getArgument(0);
            OutboxDeliveryDao.Backlog mapped = mapper.mapRow(resultSet, 0);
            Mockito.when(backlogQuery.single()).thenReturn(mapped);
            return backlogQuery;
        });

        // When
        OutboxDeliveryDao.Backlog backlog = outboxDeliveryDao.backlog();

        // Then
        Assertions.assertThat(backlog).isEqualTo(new OutboxDeliveryDao.Backlog(3, oldest));
        Mockito.verify(jdbcClient).sql(Mockito.contains("WHERE state <> 'SENT'"));
    }

    @Test
    @DisplayName("未送信が零件の場合は最古時刻なしを返す")
    void mapsEmptyBacklog() throws Exception {
        // Given
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getLong("unsent_count")).thenReturn(0L);
        Mockito.when(resultSet.getObject("oldest_occurred_at", OffsetDateTime.class)).thenReturn(null);
        JdbcClient.MappedQuerySpec<OutboxDeliveryDao.Backlog> backlogQuery = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<OutboxDeliveryDao.Backlog>>any())).thenAnswer(invocation -> {
            RowMapper<OutboxDeliveryDao.Backlog> mapper = invocation.getArgument(0);
            OutboxDeliveryDao.Backlog mapped = mapper.mapRow(resultSet, 0);
            Mockito.when(backlogQuery.single()).thenReturn(mapped);
            return backlogQuery;
        });

        // When
        OutboxDeliveryDao.Backlog backlog = outboxDeliveryDao.backlog();

        // Then
        Assertions.assertThat(backlog).isEqualTo(new OutboxDeliveryDao.Backlog(0, null));
    }
}
