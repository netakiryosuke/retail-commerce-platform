package com.netakiryosuke.ec.infrastructure.outbox;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "EC_OUTBOX_DB_TEST", matches = "true")
class OutboxDeliveryDatabaseTest {
    private static final UUID ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID FIRST_EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000011");
    private static final UUID SECOND_EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000012");
    private static final OffsetDateTime OCCURRED_AT = OffsetDateTime.parse("2026-12-30T10:00:00Z");

    private static final UUID OTHER_ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000021");
    private static final UUID OTHER_EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000031");
    private AnnotationConfigApplicationContext context;
    private JdbcOrderEventOutbox orderEventOutbox;
    private OutboxDeliveryStore outboxDeliveryStore;
    private JdbcClient jdbcClient;
    private PlatformTransactionManager transactionManager;

    @BeforeAll
    void initializeFixture() {
        String fixtureUrl = System.getenv("EC_OUTBOX_FIXTURE_DB_URL");
        String fixturePassword = System.getenv("EC_OUTBOX_FIXTURE_DB_PASSWORD");
        String fixtureToken = System.getenv("EC_OUTBOX_FIXTURE_DB_TOKEN");
        OutboxFixtureDatabase.requireFixtureUrl(fixtureUrl);
        String wrongToken = "000000000000000000000000000000000000000000000000";
        Assertions.assertThat(fixtureToken).isNotEqualTo(wrongToken);
        Assertions.assertThatThrownBy(() -> OutboxFixtureDatabase.initialize(
                fixtureUrl, fixturePassword, wrongToken)).isInstanceOf(IllegalArgumentException.class);
        JdbcClient fixtureProbe = JdbcClient.create(
                new DriverManagerDataSource(fixtureUrl, "ec_outbox_fixture", fixturePassword));
        Assertions.assertThat(fixtureProbe.sql(
                "SELECT TO_REGCLASS('public.flyway_schema_history') IS NULL").query(Boolean.class).single()).isTrue();
        DataSource dataSource = OutboxFixtureDatabase.initialize(fixtureUrl, fixturePassword, fixtureToken);
        context = new AnnotationConfigApplicationContext();
        context.registerBean(DataSource.class, () -> dataSource);
        context.register(FixtureConfiguration.class);
        context.refresh();
        orderEventOutbox = context.getBean(JdbcOrderEventOutbox.class);
        outboxDeliveryStore = context.getBean(OutboxDeliveryStore.class);
        jdbcClient = context.getBean(JdbcClient.class);
        transactionManager = context.getBean(PlatformTransactionManager.class);
        Assertions.assertThat(jdbcClient.sql("""
                SELECT version FROM public.flyway_schema_history WHERE success AND version IN ('1', '2')
                ORDER BY version
                """).query(String.class).list()).containsExactly("1", "2");
    }

    @AfterAll
    void closeFixture() {
        if (context != null) {
            context.close();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class FixtureConfiguration {
        @Bean
        JdbcClient jdbcClient(DataSource dataSource) {
            return JdbcClient.create(dataSource);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        JdbcOrderEventOutbox orderEventOutbox(JdbcClient jdbcClient) {
            return new JdbcOrderEventOutbox(jdbcClient);
        }

        @Bean
        OutboxDeliveryStore outboxDeliveryStore(JdbcClient jdbcClient) {
            return new OutboxDeliveryStore(jdbcClient);
        }
    }

    @BeforeEach
    void prepare() {
        Assertions.assertThat(jdbcClient.sql("SELECT CURRENT_DATABASE()").query(String.class).single())
                .isEqualTo("ec_outbox_test");
        jdbcClient.sql("DELETE FROM ec.outbox_events WHERE order_id IN (:orderId, :otherOrderId)")
                .param("orderId", ORDER_ID).param("otherOrderId", OTHER_ORDER_ID).update();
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
    @DisplayName("先行注文の行ロックを保持する間も別注文をclaimし、同じ注文の後続は追い越さない")
    void concurrentClaims() {
        // Given
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.executeWithoutResult(status -> {
            appendAccepted();
            appendCancelled();
            appendAccepted(OTHER_EVENT_ID, OTHER_ORDER_ID);
        });
        // When
        try (var executor = Executors.newFixedThreadPool(2)) {
            transactionTemplate.executeWithoutResult(status -> {
                jdbcClient.sql("SELECT event_id FROM ec.outbox_events WHERE event_id = :eventId FOR UPDATE")
                        .param("eventId", FIRST_EVENT_ID).query(UUID.class).single();
                try {
                    var results = executor.<Optional<ClaimedOutboxEvent>>invokeAll(
                            List.of(outboxDeliveryStore::claim, outboxDeliveryStore::claim), 10, TimeUnit.SECONDS);
                    // 別TXで先行行が必ずロックされている間に二つのclaim結果を確認する。
                    List<UUID> claimedIds = java.util.stream.Stream.concat(
                            results.get(0).get().stream(), results.get(1).get().stream())
                            .map(ClaimedOutboxEvent::eventId).toList();
                    Assertions.assertThat(claimedIds).containsExactly(OTHER_EVENT_ID);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                } catch (ExecutionException exception) {
                    throw new IllegalStateException(exception);
                }
            });
        }
        Assertions.assertThat(outboxDeliveryStore.claim().orElseThrow().eventId()).isEqualTo(FIRST_EVENT_ID);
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
    @DisplayName("実KafkaのACKを喪失した再送を別々のgroupが同じID・JSONで受け取りoffsetを確定する")
    void publishToKafka() throws Exception {
        // Given
        String bootstrapServers = System.getenv("EC_OUTBOX_KAFKA_TEST_BOOTSTRAP");
        String clusterId = System.getenv("EC_OUTBOX_KAFKA_CLUSTER_ID");
        requireFixtureKafka(bootstrapServers, clusterId);
        String topic = "retail.ec.order-events.v1";
        OutboxDeliveryConfiguration configuration = new OutboxDeliveryConfiguration();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> appendAccepted());
        ClaimedOutboxEvent claimed = outboxDeliveryStore.claim().orElseThrow();
        try (var producer = configuration.orderEventProducer(bootstrapServers);
             var firstConsumer = consumer(bootstrapServers);
             var secondConsumer = consumer(bootstrapServers)) {
            subscribeAtEnd(firstConsumer, topic);
            subscribeAtEnd(secondConsumer, topic);
            // When: 最初のACKをDBに反映できず、期限切れ後に同じイベントを再送する。
            OrderEventKafkaPublisher publisher = new OrderEventKafkaPublisher(producer);
            Assertions.assertThat(publisher.publish(claimed)).isTrue();
            jdbcClient.sql("""
                    UPDATE ec.outbox_events SET lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second'
                    WHERE event_id = :eventId
                    """).param("eventId", FIRST_EVENT_ID).update();
            ClaimedOutboxEvent reclaimed = outboxDeliveryStore.claim().orElseThrow();
            Assertions.assertThat(publisher.publish(reclaimed)).isTrue();
            Assertions.assertThat(outboxDeliveryStore.acknowledge(reclaimed)).isTrue();
            // Then
            assertReceivedTwice(firstConsumer, claimed);
            assertReceivedTwice(secondConsumer, claimed);
            Assertions.assertThat(outboxDeliveryStore.backlog().unsentCount()).isZero();
        }
    }

    private static void requireFixtureKafka(String bootstrapServers, String clusterId) throws Exception {
        if (bootstrapServers == null || !bootstrapServers.matches("127\\.0\\.0\\.1:[1-9][0-9]{0,4}")
                || clusterId == null || !clusterId.matches("[A-Za-z0-9_-]{22}")) {
            throw new IllegalArgumentException("使い捨てKafkaの接続先とcluster IDが必要です");
        }
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers))) {
            Assertions.assertThat(admin.describeCluster().clusterId().get(10, TimeUnit.SECONDS))
                    .isEqualTo(clusterId);
        }
    }

    private static KafkaConsumer<String, String> consumer(String bootstrapServers) {
        return new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG, "ec-outbox-test-" + UUID.randomUUID(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest",
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false));
    }

    private static void subscribeAtEnd(KafkaConsumer<String, String> consumer, String topic) {
        consumer.subscribe(List.of(topic));
        for (int attempt = 0; attempt < 20 && consumer.assignment().isEmpty(); attempt++) {
            consumer.poll(Duration.ofSeconds(1));
        }
        Set<TopicPartition> assignment = consumer.assignment();
        Assertions.assertThat(assignment).isNotEmpty();
        consumer.seekToEnd(assignment);
        assignment.forEach(consumer::position);
    }

    private static void assertReceivedTwice(KafkaConsumer<String, String> consumer, ClaimedOutboxEvent claimed) {
        int received = 0;
        TopicPartition partition = null;
        long lastOffset = -1;
        for (int attempt = 0; attempt < 20 && received < 2; attempt++) {
            for (var record : consumer.poll(Duration.ofSeconds(1))) {
                if (claimed.orderId().toString().equals(record.key())) {
                    Assertions.assertThat(record.value()).isEqualTo(claimed.payload());
                    Assertions.assertThat(record.offset()).isGreaterThan(lastOffset);
                    lastOffset = record.offset();
                    partition = new TopicPartition(record.topic(), record.partition());
                    received++;
                }
            }
        }
        Assertions.assertThat(received).isEqualTo(2);
        Assertions.assertThat(partition).isNotNull();
        consumer.commitSync(Map.of(partition, new OffsetAndMetadata(lastOffset + 1)));
        Assertions.assertThat(consumer.committed(Set.of(partition)).get(partition).offset())
                .isEqualTo(lastOffset + 1);
    }

    private void appendAccepted() {
        appendAccepted(FIRST_EVENT_ID, ORDER_ID);
    }

    private void appendAccepted(UUID eventId, UUID orderId) {
        String businessKey = "orderaccepted:" + orderId;
        String payload = """
                {"schemaVersion":1,"eventId":"%s","eventType":"OrderAccepted","source":"ec",
                 "orderId":"%s","memberId":"018f0000-0000-7000-8000-000000000002",
                 "orderSequence":1,"occurredAt":"2026-12-30T10:00:00Z","businessKey":"%s",
                 "correlationId":"test","payload":{"checkoutId":"018f0000-0000-7000-8000-000000000003",
                 "pointReservationId":null,"reservedPoints":0}}
                """.formatted(eventId, orderId, businessKey);
        orderEventOutbox.append(eventId, orderId, 1, businessKey,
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
