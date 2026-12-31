package com.netakiryosuke.ec.infrastructure.outbox;

import com.netakiryosuke.ec.application.port.OrderEventOutbox;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = "ec.outbox.enabled=false")
@EnabledIfEnvironmentVariable(named = "EC_OUTBOX_DB_TEST", matches = "true")
class OutboxDeliveryDatabaseTest {
    private static final UUID ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID FIRST_EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000011");
    private static final UUID SECOND_EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000012");
    private static final OffsetDateTime OCCURRED_AT = OffsetDateTime.parse("2026-12-30T10:00:00Z");

    @Autowired
    private OrderEventOutbox orderEventOutbox;
    @Autowired
    private OutboxDeliveryStore outboxDeliveryStore;
    @Autowired
    private JdbcClient jdbcClient;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void prepare() {
        Assertions.assertThat(jdbcClient.sql("SELECT CURRENT_DATABASE()").query(String.class).single())
                .isEqualTo("ec_outbox_test");
        jdbcClient.sql("DELETE FROM ec.outbox_events WHERE order_id = :orderId")
                .param("orderId", ORDER_ID).update();
    }

    @Test
    @DisplayName("業務TX外の書込を拒み、同一TXのロールバックでOutboxも消える")
    void appendRequiresTransaction() {
        // Given
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        // When / Then
        Assertions.assertThatThrownBy(this::appendAccepted)
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        transactionTemplate.executeWithoutResult(status -> {
            appendAccepted();
            status.setRollbackOnly();
        });
        Assertions.assertThat(outboxDeliveryStore.claim()).isEmpty();
    }

    @Test
    @DisplayName("後続を追い越さず、期限切れ処理権を再取得して旧担当の遅延応答を拒絶する")
    void expiredLeaseCannotAcknowledge() {
        // Given
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            appendAccepted();
            appendCancelled();
        });
        ClaimedOutboxEvent firstClaim = outboxDeliveryStore.claim().orElseThrow();
        Assertions.assertThat(firstClaim.eventId()).isEqualTo(FIRST_EVENT_ID);
        Assertions.assertThat(outboxDeliveryStore.claim()).isEmpty();
        jdbcClient.sql("""
                UPDATE ec.outbox_events SET lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE event_id = :eventId
                """).param("eventId", FIRST_EVENT_ID).update();
        // When
        ClaimedOutboxEvent reclaimed = outboxDeliveryStore.claim().orElseThrow();
        // Then
        Assertions.assertThat(reclaimed.eventId()).isEqualTo(firstClaim.eventId());
        Assertions.assertThat(reclaimed.payload()).isEqualTo(firstClaim.payload());
        Assertions.assertThat(reclaimed.leaseId()).isNotEqualTo(firstClaim.leaseId());
        Assertions.assertThat(reclaimed.attemptCount()).isEqualTo(2);
        Assertions.assertThat(outboxDeliveryStore.acknowledge(firstClaim)).isFalse();
        Assertions.assertThat(outboxDeliveryStore.retry(firstClaim)).isFalse();
        Assertions.assertThat(outboxDeliveryStore.claim()).isEmpty();
        Assertions.assertThat(outboxDeliveryStore.acknowledge(reclaimed)).isTrue();
        Assertions.assertThat(outboxDeliveryStore.claim().orElseThrow().eventId()).isEqualTo(SECOND_EVENT_ID);
    }

    @Test
    @DisplayName("失敗再試行の待機中は後続を止め、同じIDとJSONで再送する")
    void retryPreservesPayloadAndOrder() {
        // Given
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            appendAccepted();
            appendCancelled();
        });
        ClaimedOutboxEvent firstClaim = outboxDeliveryStore.claim().orElseThrow();
        // When
        Assertions.assertThat(outboxDeliveryStore.retry(firstClaim)).isTrue();
        // Then
        Assertions.assertThat(outboxDeliveryStore.claim()).isEmpty();
        jdbcClient.sql("""
                UPDATE ec.outbox_events SET next_attempt_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE event_id = :eventId
                """).param("eventId", FIRST_EVENT_ID).update();
        ClaimedOutboxEvent secondClaim = outboxDeliveryStore.claim().orElseThrow();
        Assertions.assertThat(secondClaim.eventId()).isEqualTo(FIRST_EVENT_ID);
        Assertions.assertThat(secondClaim.payload()).isEqualTo(firstClaim.payload());
        Assertions.assertThat(outboxDeliveryStore.acknowledge(secondClaim)).isTrue();
        Assertions.assertThat(outboxDeliveryStore.claim().orElseThrow().eventId()).isEqualTo(SECOND_EVENT_ID);
    }

    @Test
    @DisplayName("並行claimで同一イベントの処理権を二重取得しない")
    void concurrentClaims() throws Exception {
        // Given
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            appendAccepted();
            appendCancelled();
        });
        // When
        try (var executor = Executors.newFixedThreadPool(2)) {
            var results = executor.<java.util.Optional<ClaimedOutboxEvent>>invokeAll(
                    List.of(outboxDeliveryStore::claim, outboxDeliveryStore::claim));
            // Then
            Assertions.assertThat(results.get(0).get().stream().count()
                    + results.get(1).get().stream().count()).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("欠番と重複イベントを同じ業務TXで拒絶する")
    void invalidSequenceOrDuplicate() {
        // Given
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        // When / Then
        Assertions.assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> appendCancelled()))
                .isInstanceOf(IllegalStateException.class);
        transactionTemplate.executeWithoutResult(status -> appendAccepted());
        Assertions.assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> appendAccepted()))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(outboxDeliveryStore.backlog().unsentCount()).isEqualTo(1);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "EC_OUTBOX_KAFKA_TEST_BOOTSTRAP", matches = ".+")
    @DisplayName("実Kafkaの応答でSENTとなり、別groupが同じ注文キーとJSONを受け取る")
    void publishToKafka() {
        // Given
        String bootstrapServers = System.getenv("EC_OUTBOX_KAFKA_TEST_BOOTSTRAP");
        String topic = "retail.ec.order-events.v1";
        OutboxDeliveryConfiguration configuration = new OutboxDeliveryConfiguration();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> appendAccepted());
        ClaimedOutboxEvent claimed = outboxDeliveryStore.claim().orElseThrow();
        try (var producer = configuration.orderEventProducer(new OutboxDeliveryConfiguration.Properties(bootstrapServers));
             var firstConsumer = consumer(bootstrapServers);
             var secondConsumer = consumer(bootstrapServers)) {
            seekToEnd(firstConsumer, topic);
            seekToEnd(secondConsumer, topic);
            // When
            Assertions.assertThat(new OrderEventKafkaPublisher(producer).publish(claimed)).isTrue();
            Assertions.assertThat(outboxDeliveryStore.acknowledge(claimed)).isTrue();
            // Then
            assertReceived(firstConsumer, claimed);
            assertReceived(secondConsumer, claimed);
            Assertions.assertThat(outboxDeliveryStore.backlog().unsentCount()).isZero();
        }
    }

    private static KafkaConsumer<String, String> consumer(String bootstrapServers) {
        return new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG, "ec-outbox-test-" + UUID.randomUUID(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false));
    }

    private static void seekToEnd(KafkaConsumer<String, String> consumer, String topic) {
        List<TopicPartition> partitions = consumer.partitionsFor(topic, Duration.ofSeconds(10)).stream()
                .map(info -> new TopicPartition(topic, info.partition())).toList();
        Assertions.assertThat(partitions).isNotEmpty();
        consumer.assign(partitions);
        consumer.seekToEnd(partitions);
        partitions.forEach(consumer::position);
    }

    private static void assertReceived(KafkaConsumer<String, String> consumer, ClaimedOutboxEvent claimed) {
        for (int attempt = 0; attempt < 20; attempt++) {
            for (var record : consumer.poll(Duration.ofSeconds(1))) {
                if (claimed.orderId().toString().equals(record.key())) {
                    Assertions.assertThat(record.value()).isEqualTo(claimed.payload());
                    return;
                }
            }
        }
        Assertions.fail("Kafkaに確定済みOutboxイベントがありません");
    }

    private void appendAccepted() {
        String businessKey = "orderaccepted:" + ORDER_ID;
        String payload = """
                {"schemaVersion":1,"eventId":"%s","eventType":"OrderAccepted","source":"ec",
                 "orderId":"%s","memberId":"018f0000-0000-7000-8000-000000000002",
                 "orderSequence":1,"occurredAt":"2026-12-30T10:00:00Z","businessKey":"%s",
                 "correlationId":"test","payload":{"checkoutId":"018f0000-0000-7000-8000-000000000003",
                 "pointReservationId":null,"reservedPoints":0}}
                """.formatted(FIRST_EVENT_ID, ORDER_ID, businessKey);
        orderEventOutbox.append(FIRST_EVENT_ID, ORDER_ID, 1, businessKey,
                "OrderAccepted", OCCURRED_AT, payload);
    }

    private void appendCancelled() {
        String businessKey = "ordercancelled:" + ORDER_ID + ":fixture-cancellation";
        String payload = """
                {"schemaVersion":1,"eventId":"%s","eventType":"OrderCancelled","source":"ec",
                 "orderId":"%s","memberId":"018f0000-0000-7000-8000-000000000002",
                 "orderSequence":2,"occurredAt":"2026-12-30T10:00:00Z","businessKey":"%s",
                 "correlationId":"test","payload":{"cancellationId":"fixture-cancellation",
                 "pointReservationId":null,"reservedPoints":0}}
                """.formatted(SECOND_EVENT_ID, ORDER_ID, businessKey);
        orderEventOutbox.append(SECOND_EVENT_ID, ORDER_ID, 2, businessKey,
                "OrderCancelled", OCCURRED_AT, payload);
    }
}
