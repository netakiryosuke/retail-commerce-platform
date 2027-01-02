package com.netakiryosuke.core.infrastructure.consumer;

import com.netakiryosuke.core.application.service.SalesApplicationService;
import com.netakiryosuke.core.domain.event.ShipmentEvent;
import com.netakiryosuke.core.infrastructure.serialization.ShipmentEventDecoder;
import java.util.Objects;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;

@Component
public class ShipmentEventConsumer {
    private static final String TOPIC = "retail.ec.order-events.v1";

    private final ShipmentEventDecoder decoder;
    private final SalesApplicationService sales;

    public ShipmentEventConsumer(ShipmentEventDecoder decoder, SalesApplicationService sales) {
        this.decoder = decoder;
        this.sales = sales;
    }

    public void consume(ConsumerRecord<byte[], byte[]> record) {
        if (!Objects.equals(record.topic(), TOPIC)) {
            throw new IllegalArgumentException("Invalid shipment event topic");
        }
        ShipmentEvent event = decoder.decode(record.key(), record.value());
        sales.postShipment(event);
    }
}
