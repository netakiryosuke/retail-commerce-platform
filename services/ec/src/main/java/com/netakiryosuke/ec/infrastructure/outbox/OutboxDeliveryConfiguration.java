package com.netakiryosuke.ec.infrastructure.outbox;

import java.util.Map;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "ec.outbox", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(OutboxDeliveryConfiguration.Properties.class)
@EnableScheduling
class OutboxDeliveryConfiguration {
    @ConfigurationProperties(prefix = "ec.outbox")
    record Properties(String bootstrapServers) {
    }

    @Bean(destroyMethod = "close")
    Producer<String, String> orderEventProducer(Properties properties) {
        if (properties.bootstrapServers() == null || properties.bootstrapServers().isBlank()) {
            throw new IllegalStateException("Outbox Kafka接続先が必要です");
        }
        return new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.bootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                ProducerConfig.MAX_BLOCK_MS_CONFIG, 10000,
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 10000,
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 30000,
                ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5));
    }

    @Bean
    OrderEventKafkaPublisher orderEventKafkaPublisher(Producer<String, String> orderEventProducer) {
        return new OrderEventKafkaPublisher(orderEventProducer);
    }

    @Bean
    OutboxDeliveryJob outboxDeliveryJob(OutboxDeliveryStore outboxDeliveryStore,
            OrderEventKafkaPublisher orderEventKafkaPublisher) {
        return new OutboxDeliveryJob(outboxDeliveryStore, orderEventKafkaPublisher);
    }
}
