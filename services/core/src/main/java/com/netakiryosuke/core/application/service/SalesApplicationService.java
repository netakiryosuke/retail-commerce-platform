package com.netakiryosuke.core.application.service;

import com.netakiryosuke.core.application.port.CostLookupPort;
import com.netakiryosuke.core.application.port.SalesIdGenerator;
import com.netakiryosuke.core.domain.entity.InboundEvent;
import com.netakiryosuke.core.domain.entity.OrderEventProgress;
import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.event.ShipmentEvent;
import com.netakiryosuke.core.domain.repository.InboundEventRepository;
import com.netakiryosuke.core.domain.repository.OrderEventProgressRepository;
import com.netakiryosuke.core.domain.repository.SaleDocumentRepository;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.EffectiveCost;
import com.netakiryosuke.core.domain.valueobject.OrderEventProgressState;
import com.netakiryosuke.core.domain.valueobject.OrderEventType;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SalesApplicationService {
    private static final int COST_BATCH_SIZE = 100;

    private final InboundEventRepository inboundEvents;
    private final OrderEventProgressRepository progressRepository;
    private final SaleDocumentRepository sales;
    private final @Nullable CostLookupPort costLookup;
    private final @Nullable SalesIdGenerator identifiers;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public SalesApplicationService(InboundEventRepository inboundEvents, OrderEventProgressRepository progressRepository,
            SaleDocumentRepository sales, @Nullable CostLookupPort costLookup, @Nullable SalesIdGenerator identifiers,
            TransactionTemplate transactions, Clock clock) {
        this.inboundEvents = inboundEvents;
        this.progressRepository = progressRepository;
        this.sales = sales;
        this.costLookup = costLookup;
        this.identifiers = identifiers;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.NEVER)
    public void postShipment(ShipmentEvent shipmentEvent) {
        Objects.requireNonNull(shipmentEvent, "Shipment event is required");
        InboundEvent evidence = evidence(shipmentEvent, clock.instant());
        boolean alreadyPosted = Boolean.TRUE.equals(transactions.execute(status -> {
            OrderEventProgress progress = lockProgress(evidence);
            if (isReplay(evidence, progress, shipmentEvent.shipmentId())) {
                return true;
            }
            progress.advance(evidence);
            return false;
        }));
        if (alreadyPosted) {
            return;
        }

        List<UUID> skuIds = shipmentEvent.lines().stream()
                .filter(line -> line.lineType() == SaleLineType.PRODUCT)
                .map(line -> line.product().skuId())
                .distinct()
                .toList();
        Map<UUID, CostSnapshot> costs = lookupCosts(skuIds, shipmentEvent.occurredAt());

        transactions.executeWithoutResult(status -> {
            InboundEvent recorded = evidence(shipmentEvent, clock.instant());
            OrderEventProgress progress = lockProgress(recorded);
            if (isReplay(recorded, progress, shipmentEvent.shipmentId())) {
                return;
            }
            OrderEventProgress advanced = progress.advance(recorded);
            SalesIdGenerator generator = identifiers;
            if (generator == null) {
                throw new IllegalStateException("Sales identifier generation unavailable");
            }
            Instant postedAt = recorded.processedAt();
            List<SaleLine> lines = shipmentEvent.lines().stream()
                    .map(line -> new SaleLine(generator.next(postedAt), line.lineId(), line.lineType(),
                            line.product(), line.quantity(), line.amounts(), line.usedPoints(), line.earnedPoints(),
                            line.taxRateBasisPoints(), line.product() == null ? null : costs.get(line.product().skuId())))
                    .toList();
            SaleDocument document = SaleDocument.post(generator.next(postedAt), shipmentEvent.orderId(),
                    shipmentEvent.shipmentId(), recorded.eventId(),
                    PostingTime.recorded(shipmentEvent.occurredAt(), postedAt), shipmentEvent.amounts(), lines);
            inboundEvents.save(recorded);
            sales.save(document);
            progressRepository.save(advanced);
        });
    }

    private InboundEvent evidence(ShipmentEvent event, Instant processedAt) {
        return new InboundEvent(event.eventId(), event.orderId(), event.orderSequence(), event.businessKey(),
                event.payloadHash(), OrderEventType.ORDER_SHIPPED, processedAt);
    }

    private OrderEventProgress lockProgress(InboundEvent evidence) {
        return progressRepository.findByIdForUpdate(evidence.orderId())
                .orElseThrow(() -> new IllegalStateException("Preceding order event is not processed"));
    }

    private boolean isReplay(InboundEvent evidence, OrderEventProgress progress, UUID shipmentId) {
        List<InboundEvent> previous = inboundEvents.findByEvidenceKeys(evidence);
        if (previous.isEmpty()) {
            return false;
        }
        if (previous.size() != 1 || !previous.getFirst().matchesEvidence(evidence)) {
            throw new IllegalStateException("Conflicting inbound event evidence");
        }
        if (progress.state() != OrderEventProgressState.SHIPPED || progress.lastSequence() < evidence.orderSequence()
                || sales.findByOrderIdAndSourceShipmentId(evidence.orderId(), shipmentId)
                        .filter(document -> document.eventId().equals(evidence.eventId())).isEmpty()) {
            throw new IllegalStateException("Inconsistent shipment posting evidence");
        }
        return true;
    }

    private Map<UUID, CostSnapshot> lookupCosts(List<UUID> skuIds, Instant occurredAt) {
        if (skuIds.isEmpty()) {
            return Map.of();
        }
        CostLookupPort port = costLookup;
        if (port == null) {
            throw new IllegalStateException("Product cost lookup unavailable");
        }
        List<EffectiveCost> costs = new ArrayList<>();
        for (int start = 0; start < skuIds.size(); start += COST_BATCH_SIZE) {
            List<UUID> batch = skuIds.subList(start, Math.min(skuIds.size(), start + COST_BATCH_SIZE));
            List<EffectiveCost> results = port.lookupEffectiveCosts(batch, occurredAt);
            EffectiveCost.resolve(Set.copyOf(batch), occurredAt, results);
            costs.addAll(results);
        }
        return EffectiveCost.resolve(Set.copyOf(skuIds), occurredAt, costs);
    }
}
