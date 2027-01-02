package com.netakiryosuke.ec.infrastructure.integration;

import com.netakiryosuke.ec.domain.event.OrderEvent;
import com.netakiryosuke.ec.domain.repository.OrderEventRepository;
import com.netakiryosuke.ec.configuration.OutboxPublisherProperties;
import com.netakiryosuke.ec.infrastructure.dao.OutboxDeliveryDao.ClaimedOutboxEvent;
import com.netakiryosuke.ec.infrastructure.dao.OutboxDeliveryDao;
import com.netakiryosuke.ec.infrastructure.job.OutboxDeliveryJob;
import com.netakiryosuke.ec.infrastructure.publisher.OrderEventKafkaPublisher;
import com.netakiryosuke.ec.infrastructure.repository.JdbcOrderEventRepository;
import com.netakiryosuke.ec.test.support.OutboxFixtureDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "EC_OUTBOX_DB_TEST", matches = "true")
class TypedOutboxIntegrationTest {
    private static final UUID ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID FIRST_EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000011");
    private static final UUID SECOND_EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000012");
    private static final Instant OCCURRED_AT = Instant.parse("2026-12-30T10:00:00Z");

    private static final UUID MEMBER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000002");
    private static final UUID CHECKOUT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000003");
    private static final UUID SHIPMENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000004");
    private static final UUID RETURN_ID = UUID.fromString("018f0000-0000-7000-8000-000000000005");
    private static final UUID LINE_ID = UUID.fromString("018f0000-0000-7000-8000-000000000006");
    private static final UUID THIRD_EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000013");
    private static final UUID OTHER_ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000021");
    private static final UUID OTHER_EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000031");
    private AnnotationConfigApplicationContext context;
    private OrderEventRepository orderEventRepository;
    private OutboxDeliveryDao outboxDeliveryDao;
    private JdbcClient jdbcClient;
    private PlatformTransactionManager transactionManager;
    private DataSource fixtureDataSource;
    private String fixtureToken;

    @BeforeAll
    void initializeFixture() throws SQLException {
        String fixtureUrl = System.getenv("EC_OUTBOX_FIXTURE_DB_URL");
        String fixturePassword = System.getenv("EC_OUTBOX_FIXTURE_DB_PASSWORD");
        fixtureToken = System.getenv("EC_OUTBOX_FIXTURE_DB_TOKEN");
        String serverAddress = System.getenv("EC_OUTBOX_FIXTURE_DB_SERVER_ADDRESS");
        int serverPort = Integer.parseInt(System.getenv("EC_OUTBOX_FIXTURE_DB_SERVER_PORT"));
        String dataDirectory = System.getenv("EC_OUTBOX_FIXTURE_DB_DATA_DIR");
        OutboxFixtureDatabase.requireFixtureUrl(fixtureUrl);
        String wrongToken = "000000000000000000000000000000000000000000000000";
        Assertions.assertThat(fixtureToken).isNotEqualTo(wrongToken);
        Assertions.assertThatThrownBy(() -> OutboxFixtureDatabase.initialize(
                fixtureUrl, fixturePassword, wrongToken, serverAddress, serverPort, dataDirectory))
                .isInstanceOf(SQLException.class);
        Assertions.assertThatThrownBy(() -> OutboxFixtureDatabase.initialize(
                fixtureUrl, fixturePassword, fixtureToken, "0.0.0.0", serverPort, dataDirectory))
                .isInstanceOf(SQLException.class);
        int wrongPort = serverPort == 65535 ? serverPort - 1 : serverPort + 1;
        Assertions.assertThatThrownBy(() -> OutboxFixtureDatabase.initialize(
                fixtureUrl, fixturePassword, fixtureToken, serverAddress, wrongPort, dataDirectory))
                .isInstanceOf(SQLException.class);
        Assertions.assertThatThrownBy(() -> OutboxFixtureDatabase.initialize(
                fixtureUrl, fixturePassword, fixtureToken, serverAddress, serverPort, "/not-this-fixture"))
                .isInstanceOf(SQLException.class);
        JdbcClient fixtureProbe = JdbcClient.create(OutboxFixtureDatabase.guarded(
                fixtureUrl, fixturePassword, fixtureToken, serverAddress, serverPort, dataDirectory));
        Assertions.assertThat(fixtureProbe.sql(
                "SELECT TO_REGCLASS('public.flyway_schema_history') IS NULL").query(Boolean.class).single()).isTrue();
        fixtureDataSource = OutboxFixtureDatabase.initialize(
                fixtureUrl, fixturePassword, fixtureToken, serverAddress, serverPort, dataDirectory);
        context = new AnnotationConfigApplicationContext();
        context.registerBean(DataSource.class, () -> fixtureDataSource);
        context.register(FixtureConfiguration.class);
        context.refresh();
        orderEventRepository = context.getBean(OrderEventRepository.class);
        outboxDeliveryDao = context.getBean(OutboxDeliveryDao.class);
        jdbcClient = context.getBean(JdbcClient.class);
        transactionManager = context.getBean(PlatformTransactionManager.class);
        Assertions.assertThat(jdbcClient.sql("""
                SELECT version FROM public.flyway_schema_history
                ORDER BY installed_rank
                """).query(String.class).list()).containsExactly("1", "2", "3", "4", "5", "6", "900000");
        Assertions.assertThat(jdbcClient.sql("""
                SELECT NOT EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE NOT success)
                """).query(Boolean.class).single()).isTrue();
        Assertions.assertThat(jdbcClient.sql("""
                SELECT EXISTS (SELECT 1 FROM pg_constraint
                    WHERE conrelid = CAST('ec.outbox_events' AS REGCLASS)
                      AND confrelid = CAST('ec.ec_orders' AS REGCLASS) AND contype = 'f')
                """).query(Boolean.class).single()).isTrue();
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
        OrderEventRepository orderEventRepository(JdbcClient jdbcClient) {
            return new JdbcOrderEventRepository(jdbcClient);
        }

        @Bean
        OutboxDeliveryDao outboxDeliveryDao(JdbcClient jdbcClient) {
            return new OutboxDeliveryDao(jdbcClient);
        }
    }

    @BeforeEach
    void prepare() {
        jdbcClient.sql("DELETE FROM ec.outbox_events WHERE order_id IN (:orderId, :otherOrderId)")
                .param("orderId", ORDER_ID).param("otherOrderId", OTHER_ORDER_ID).update();
        jdbcClient.sql("DELETE FROM ec.ec_orders WHERE id IN (:orderId, :otherOrderId)")
                .param("orderId", ORDER_ID).param("otherOrderId", OTHER_ORDER_ID).update();
        jdbcClient.sql("DELETE FROM ec.payment_attempts WHERE order_candidate_id IN (:orderId, :otherOrderId)")
                .param("orderId", ORDER_ID).param("otherOrderId", OTHER_ORDER_ID).update();
        jdbcClient.sql("DELETE FROM ec.checkouts WHERE id IN (:orderId, :otherOrderId)")
                .param("orderId", ORDER_ID).param("otherOrderId", OTHER_ORDER_ID).update();
        jdbcClient.sql("DELETE FROM ec.carts WHERE id IN (:orderId, :otherOrderId)")
                .param("orderId", ORDER_ID).param("otherOrderId", OTHER_ORDER_ID).update();
    }

    @Test
    @DisplayName("既存接続でfixture markerが変更された場合も次の物理接続を拒絶する")
    void markerRecheckedOnEveryConnection() throws SQLException {
        // Given
        String wrongToken = "000000000000000000000000000000000000000000000000";
        Throwable failure;
        // When
        try (Connection connection = fixtureDataSource.getConnection();
                PreparedStatement update = connection.prepareStatement(
                        "UPDATE fixture_control.fixture_markers SET marker = ?")) {
            update.setString(1, wrongToken);
            update.executeUpdate();
            try {
                failure = Assertions.catchThrowable(() -> {
                    try (Connection unexpected = fixtureDataSource.getConnection()) {
                        unexpected.isValid(1);
                    }
                });
            } finally {
                update.setString(1, fixtureToken);
                update.executeUpdate();
            }
        }
        // Then
        Assertions.assertThat(failure).isInstanceOf(SQLException.class);
        Assertions.assertThat(jdbcClient.sql("SELECT 1").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    @DisplayName("業務TX外の書込を拒み、同一TXのロールバックでOutboxも消える")
    void appendRequiresTransaction() {
        // Given
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        // When
        Throwable outsideTransaction = Assertions.catchThrowable(this::appendAccepted);
        transactionTemplate.executeWithoutResult(status -> {
            insertOrder(ORDER_ID, MEMBER_ID);
            appendAccepted();
            status.setRollbackOnly();
        });
        // Then
        Assertions.assertThat(outsideTransaction).isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThat(outboxDeliveryDao.claim()).isEmpty();
        Assertions.assertThat(orderCount(ORDER_ID)).isZero();
    }

    @Test
    @DisplayName("後続を追い越さず、期限切れ処理権を再取得して旧担当の遅延応答を拒絶する")
    void expiredLeaseCannotAcknowledge() {
        // Given
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            insertOrder(ORDER_ID, MEMBER_ID);
            appendAccepted();
            appendCancelled();
        });
        ClaimedOutboxEvent firstClaim = outboxDeliveryDao.claim().orElseThrow();
        Assertions.assertThat(firstClaim.eventId()).isEqualTo(FIRST_EVENT_ID);
        Assertions.assertThat(outboxDeliveryDao.claim()).isEmpty();
        jdbcClient.sql("""
                UPDATE ec.outbox_events SET lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE event_id = :eventId
                """).param("eventId", FIRST_EVENT_ID).update();
        // When
        ClaimedOutboxEvent reclaimed = outboxDeliveryDao.claim().orElseThrow();
        // Then
        Assertions.assertThat(reclaimed.eventId()).isEqualTo(firstClaim.eventId());
        Assertions.assertThat(reclaimed.payload()).isEqualTo(firstClaim.payload());
        Assertions.assertThat(reclaimed.leaseId()).isNotEqualTo(firstClaim.leaseId());
        Assertions.assertThat(reclaimed.attemptCount()).isEqualTo(2);
        Assertions.assertThat(outboxDeliveryDao.acknowledge(firstClaim)).isFalse();
        Assertions.assertThat(outboxDeliveryDao.retry(firstClaim)).isFalse();
        Assertions.assertThat(outboxDeliveryDao.claim()).isEmpty();
        Assertions.assertThat(outboxDeliveryDao.acknowledge(reclaimed)).isTrue();
        Assertions.assertThat(outboxDeliveryDao.claim().orElseThrow().eventId()).isEqualTo(SECOND_EVENT_ID);
    }

    @Test
    @DisplayName("失敗再試行の待機中は後続を止め、同じIDとJSONで再送する")
    void retryPreservesPayloadAndOrder() {
        // Given
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            insertOrder(ORDER_ID, MEMBER_ID);
            appendAccepted();
            appendCancelled();
        });
        ClaimedOutboxEvent firstClaim = outboxDeliveryDao.claim().orElseThrow();
        // When
        Assertions.assertThat(outboxDeliveryDao.retry(firstClaim)).isTrue();
        // Then
        Assertions.assertThat(outboxDeliveryDao.claim()).isEmpty();
        jdbcClient.sql("""
                UPDATE ec.outbox_events SET next_attempt_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE event_id = :eventId
                """).param("eventId", FIRST_EVENT_ID).update();
        ClaimedOutboxEvent secondClaim = outboxDeliveryDao.claim().orElseThrow();
        Assertions.assertThat(secondClaim.eventId()).isEqualTo(FIRST_EVENT_ID);
        Assertions.assertThat(secondClaim.payload()).isEqualTo(firstClaim.payload());
        Assertions.assertThat(outboxDeliveryDao.acknowledge(secondClaim)).isTrue();
        Assertions.assertThat(outboxDeliveryDao.claim().orElseThrow().eventId()).isEqualTo(SECOND_EVENT_ID);
    }

    @Test
    @DisplayName("先行注文の行ロックを保持する間も別注文をclaimし、同じ注文の後続は追い越さない")
    void concurrentClaims() {
        // Given
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.executeWithoutResult(status -> {
            insertOrder(ORDER_ID, MEMBER_ID);
            appendAccepted();
            appendCancelled();
            insertOrder(OTHER_ORDER_ID, MEMBER_ID);
            appendAccepted(OTHER_EVENT_ID, OTHER_ORDER_ID);
        });
        // When
        List<UUID> claimedIds;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            claimedIds = transactionTemplate.execute(status -> {
                jdbcClient.sql("SELECT event_id FROM ec.outbox_events WHERE event_id = :eventId FOR UPDATE")
                        .param("eventId", FIRST_EVENT_ID).query(UUID.class).single();
                try {
                    List<Future<Optional<ClaimedOutboxEvent>>> results = executor.<Optional<ClaimedOutboxEvent>>invokeAll(
                            List.of(outboxDeliveryDao::claim, outboxDeliveryDao::claim), 10, TimeUnit.SECONDS);
                    // 別TXで先行行が必ずロックされている間に二つのclaim結果を確認する。
                    return Stream.concat(results.get(0).get().stream(), results.get(1).get().stream())
                            .map(ClaimedOutboxEvent::eventId).toList();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                } catch (ExecutionException exception) {
                    throw new IllegalStateException(exception);
                }
            });
        }
        // Then
        Assertions.assertThat(claimedIds).containsExactly(OTHER_EVENT_ID);
        Assertions.assertThat(outboxDeliveryDao.claim().orElseThrow().eventId()).isEqualTo(FIRST_EVENT_ID);
    }

    @Test
    @DisplayName("欠番・異なる再送・同業務キー別ID・会員不一致を拒絶し、完全同一再送は一件だけ保存する")
    void invalidSequenceOrDuplicate() {
        // Given
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.executeWithoutResult(status -> insertOrder(ORDER_ID, MEMBER_ID));
        // When
        Throwable missingSequence = Assertions.catchThrowable(() ->
                transactionTemplate.executeWithoutResult(status -> appendCancelled()));
        Throwable wrongMember = Assertions.catchThrowable(() -> transactionTemplate.executeWithoutResult(status ->
                appendAccepted(FIRST_EVENT_ID, ORDER_ID, OTHER_ORDER_ID, "correlation")));
        List<OrderEvent> savedAndReplayed = transactionTemplate.execute(status ->
                List.of(appendAccepted(), appendAccepted()));
        Throwable changedPayload = Assertions.catchThrowable(() -> transactionTemplate.executeWithoutResult(status ->
                appendAccepted(FIRST_EVENT_ID, ORDER_ID, MEMBER_ID, "different-correlation")));
        Throwable changedEventId = Assertions.catchThrowable(() -> transactionTemplate.executeWithoutResult(status ->
                appendAccepted(SECOND_EVENT_ID, ORDER_ID, MEMBER_ID, "correlation")));
        // Then
        Assertions.assertThat(missingSequence).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(wrongMember).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(changedPayload).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(changedEventId).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(savedAndReplayed).hasSize(2);
        Assertions.assertThat(savedAndReplayed.getFirst().eventId()).isEqualTo(FIRST_EVENT_ID);
        Assertions.assertThat(savedAndReplayed.getLast()).isEqualTo(savedAndReplayed.getFirst());
        Assertions.assertThat(outboxDeliveryDao.backlog().unsentCount()).isEqualTo(1);
        Assertions.assertThat(jdbcClient.sql("SELECT business_key FROM ec.outbox_events WHERE event_id = :eventId")
                .param("eventId", FIRST_EVENT_ID).query(String.class).single())
                .isEqualTo("orderaccepted:" + ORDER_ID);
    }

    @Test
    @DisplayName("実注文行を別TXがロックしている間はappendが待機して処理権を取得できない")
    void orderLockAndOwnership() throws Exception {
        // Given
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.executeWithoutResult(status -> insertOrder(ORDER_ID, MEMBER_ID));
        // When
        Throwable lockedFailure;
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            lockedFailure = transactionTemplate.execute(status -> {
                jdbcClient.sql("SELECT id FROM ec.ec_orders WHERE id = :orderId FOR UPDATE")
                        .param("orderId", ORDER_ID).query(UUID.class).single();
                Future<?> blocked = executor.submit(() -> transactionTemplate.executeWithoutResult(workerStatus -> {
                    jdbcClient.sql("SET LOCAL lock_timeout = '500ms'").update();
                    appendAccepted();
                }));
                // 元注文ロックを保持したまま別TXの結果を取得する。
                Throwable failure = Assertions.catchThrowable(() -> blocked.get(5, TimeUnit.SECONDS));
                Assertions.assertThat(outboxDeliveryDao.backlog().unsentCount()).isZero();
                return failure;
            });
        }
        transactionTemplate.executeWithoutResult(status -> appendAccepted());
        // Then
        Assertions.assertThat(lockedFailure).isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        Assertions.assertThat(lockedFailure.getCause()).hasMessage("Outboxの永続化に失敗しました").hasNoCause();
        Assertions.assertThat(outboxDeliveryDao.backlog().unsentCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("取消済み注文の返品を拒絶し、先行出荷の正本IDと連続したsequenceを照合する")
    void refundRequiresPriorShipment() {
        // Given
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.executeWithoutResult(status -> {
            insertOrder(ORDER_ID, MEMBER_ID);
            appendAccepted();
            appendCancelled();
        });
        // When
        Throwable cancelledOrder = Assertions.catchThrowable(() -> transactionTemplate.executeWithoutResult(status ->
                appendRefund(ORDER_ID, SHIPMENT_ID, 3)));
        transactionTemplate.executeWithoutResult(status -> {
            insertOrder(OTHER_ORDER_ID, MEMBER_ID);
            appendAccepted(OTHER_EVENT_ID, OTHER_ORDER_ID);
            appendShipped(OTHER_ORDER_ID);
        });
        Throwable wrongShipment = Assertions.catchThrowable(() -> transactionTemplate.executeWithoutResult(status ->
                appendRefund(OTHER_ORDER_ID, OTHER_ORDER_ID, 3)));
        Throwable missingSequence = Assertions.catchThrowable(() -> transactionTemplate.executeWithoutResult(status ->
                appendRefund(OTHER_ORDER_ID, SHIPMENT_ID, 4)));
        transactionTemplate.executeWithoutResult(status -> appendRefund(OTHER_ORDER_ID, SHIPMENT_ID, 3));
        // Then
        Assertions.assertThat(cancelledOrder).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(wrongShipment).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(missingSequence).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(jdbcClient.sql("SELECT business_key FROM ec.outbox_events WHERE event_id = :eventId")
                .param("eventId", THIRD_EVENT_ID).query(String.class).single())
                .isEqualTo("returnrefunded:" + RETURN_ID);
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
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            insertOrder(ORDER_ID, MEMBER_ID);
            appendAccepted();
        });
        ClaimedOutboxEvent claimed = outboxDeliveryDao.claim().orElseThrow();
        boolean staleAcknowledgement;
        // When
        try (KafkaConsumer<String, String> firstConsumer = consumer(bootstrapServers);
             KafkaConsumer<String, String> secondConsumer = consumer(bootstrapServers)) {
            subscribeAtEnd(firstConsumer, topic);
            subscribeAtEnd(secondConsumer, topic);
            // 最初のACKをDBに反映できず、期限切れ後に同じイベントを再送する。
            DefaultKafkaProducerFactory<String, String> firstProducerFactory = producerFactory(bootstrapServers);
            KafkaTemplate<String, String> firstKafkaTemplate = new KafkaTemplate<>(firstProducerFactory);
            firstKafkaTemplate.setProducerListener(null);
            try {
                Assertions.assertThat(new OrderEventKafkaPublisher(firstKafkaTemplate,
                        new OutboxPublisherProperties(topic, Duration.ofSeconds(40))).publish(claimed)).isTrue();
            } finally {
                closeProducer(firstKafkaTemplate, firstProducerFactory);
            }
            jdbcClient.sql("""
                    UPDATE ec.outbox_events SET lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second'
                    WHERE event_id = :eventId
                    """).param("eventId", FIRST_EVENT_ID).update();
            DefaultKafkaProducerFactory<String, String> restartedProducerFactory = producerFactory(bootstrapServers);
            KafkaTemplate<String, String> restartedKafkaTemplate = new KafkaTemplate<>(restartedProducerFactory);
            restartedKafkaTemplate.setProducerListener(null);
            try {
                new OutboxDeliveryJob(outboxDeliveryDao,
                        new OrderEventKafkaPublisher(restartedKafkaTemplate,
                                new OutboxPublisherProperties(topic, Duration.ofSeconds(40)))).deliverNext();
            } finally {
                closeProducer(restartedKafkaTemplate, restartedProducerFactory);
            }
            staleAcknowledgement = outboxDeliveryDao.acknowledge(claimed);
            assertReceivedTwice(firstConsumer, claimed);
            assertReceivedTwice(secondConsumer, claimed);
        }
        // Then
        Assertions.assertThat(staleAcknowledgement).isFalse();
        Assertions.assertThat(outboxDeliveryDao.backlog().unsentCount()).isZero();
    }

    private static DefaultKafkaProducerFactory<String, String> producerFactory(String bootstrapServers) {
        DefaultKafkaProducerFactory<String, String> producerFactory = new DefaultKafkaProducerFactory<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                ProducerConfig.MAX_BLOCK_MS_CONFIG, 10000,
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 10000,
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 30000,
                ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5));
        producerFactory.setPhysicalCloseTimeout(10);
        return producerFactory;
    }

    private static void closeProducer(KafkaTemplate<String, String> kafkaTemplate,
            DefaultKafkaProducerFactory<String, String> producerFactory) {
        try {
            kafkaTemplate.destroy();
        } finally {
            producerFactory.destroy();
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
            for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofSeconds(1))) {
                if (Objects.equals(claimed.orderId().toString(), record.key())) {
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

    private void insertOrder(UUID orderId, UUID memberId) {
        jdbcClient.sql("""
                INSERT INTO ec.carts (id, owner_member_id, version, created_at, updated_at, state)
                VALUES (:orderId, :memberId, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'CLAIMED')
                """)
                .param("orderId", orderId)
                .param("memberId", memberId)
                .update();
        jdbcClient.sql("""
                INSERT INTO ec.checkouts (id, cart_id, member_id, cart_version, state, inventory_reservation_id,
                    expires_at, requested_points, quote_id, quote_version, gross_yen, tax_yen, net_yen,
                    discount_yen, shipping_yen, charge_yen, created_at, version)
                VALUES (:orderId, :orderId, :memberId, 0, 'COMPLETED', :orderId, CURRENT_TIMESTAMP,
                    0, :orderId, 0, 0, 0, 0, 0, 0, 0, CURRENT_TIMESTAMP, 0)
                """)
                .param("orderId", orderId)
                .param("memberId", memberId)
                .update();
        jdbcClient.sql("""
                INSERT INTO ec.payment_attempts (id, checkout_id, order_candidate_id, state, quote_id,
                    quote_version, charge_yen, points, point_reservation_decision,
                    external_operation_keys, version, created_at)
                VALUES (:orderId, :orderId, :orderId, 'ACCEPTED', :orderId, 0, 0, 0,
                    'NOT_REQUIRED', CAST('{}' AS JSONB), 0, CURRENT_TIMESTAMP)
                """)
                .param("orderId", orderId)
                .update();
        jdbcClient.sql("""
                INSERT INTO ec.ec_orders (id, order_number, checkout_id, attempt_id, member_id, state,
                    agreed_gross_yen, agreed_charge_yen, agreed_discount_yen, agreed_shipping_yen,
                    point_total, earned_rule_version, inventory_reservation_id, accepted_at, version)
                VALUES (:orderId, :orderNumber, :orderId, :orderId, :memberId, 'ACCEPTED',
                    0, 0, 0, 0, 0, 'fixture', :orderId, CURRENT_TIMESTAMP, 0)
                """)
                .param("orderId", orderId)
                .param("orderNumber", orderId.toString())
                .param("memberId", memberId)
                .update();
    }

    private long orderCount(UUID orderId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM ec.ec_orders WHERE id = :orderId")
                .param("orderId", orderId).query(Long.class).single();
    }

    private OrderEvent appendAccepted() {
        return appendAccepted(FIRST_EVENT_ID, ORDER_ID);
    }

    private OrderEvent appendAccepted(UUID eventId, UUID orderId) {
        return appendAccepted(eventId, orderId, MEMBER_ID, "correlation");
    }

    private OrderEvent appendAccepted(UUID eventId, UUID orderId, UUID memberId, String correlationId) {
        return orderEventRepository.save(new OrderEvent(eventId, orderId, memberId, 1, OCCURRED_AT,
                correlationId, new OrderEvent.Accepted(CHECKOUT_ID, null, 0)));
    }

    private void appendCancelled() {
        orderEventRepository.save(new OrderEvent(SECOND_EVENT_ID, ORDER_ID, MEMBER_ID, 2, OCCURRED_AT,
                "correlation", new OrderEvent.Cancelled("fixture-cancellation", null, 0)));
    }

    private void appendShipped(UUID orderId) {
        UUID shippedEventId = UUID.fromString("018f0000-0000-7000-8000-000000000032");
        OrderEvent.Amounts amounts = new OrderEvent.Amounts(100, 0, 100, 10, 90);
        OrderEvent.ProductReference product = new OrderEvent.ProductReference(CHECKOUT_ID,
                "試験商品", RETURN_ID, "試験分類");
        OrderEvent.ShipmentLine line = new OrderEvent.ShipmentLine(LINE_ID, OrderEvent.LineType.PRODUCT,
                product, 1, amounts, 1000, 0, 1);
        orderEventRepository.save(new OrderEvent(shippedEventId, orderId, MEMBER_ID, 2, OCCURRED_AT,
                "correlation", new OrderEvent.Shipped(SHIPMENT_ID, null, amounts, 1, "fixture-v1", List.of(line))));
    }

    private void appendRefund(UUID orderId, UUID shipmentId, long sequence) {
        OrderEvent.Amounts amounts = new OrderEvent.Amounts(100, 0, 100, 10, 90);
        OrderEvent.RefundLine line = new OrderEvent.RefundLine(LINE_ID, OrderEvent.LineType.PRODUCT,
                1, 1, amounts, 1000, 0, 1);
        orderEventRepository.save(new OrderEvent(THIRD_EVENT_ID, orderId, MEMBER_ID, sequence, OCCURRED_AT,
                "correlation", new OrderEvent.Refunded(RETURN_ID, shipmentId, amounts, 0, 1, List.of(line))));
    }
}
