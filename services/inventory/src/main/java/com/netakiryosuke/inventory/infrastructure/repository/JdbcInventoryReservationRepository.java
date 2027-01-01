package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.repository.InventoryReservationRepository;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReleaseReason;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import com.netakiryosuke.inventory.infrastructure.dao.InventoryReservationDao;
import com.netakiryosuke.inventory.infrastructure.dto.InventoryReservationRow;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcInventoryReservationRepository implements InventoryReservationRepository {
    private final InventoryReservationDao dao;

    public JdbcInventoryReservationRepository(InventoryReservationDao dao) {
        this.dao = dao;
    }

    @Override
    public Optional<InventoryReservation> findById(ReservationId reservationId) {
        return restore(dao.selectById(reservationId.value()));
    }

    @Override
    public Optional<InventoryReservation> findByCheckoutId(CheckoutId checkoutId) {
        return restore(dao.selectByCheckoutId(checkoutId.value()));
    }

    @Override
    public List<InventoryReservation> findBySkuIds(List<SkuId> skuIds) {
        List<UUID> ids = skuIds.stream().map(SkuId::value).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return dao.selectBySkuIds(ids).stream()
                .collect(Collectors.groupingBy(InventoryReservationRow::id, LinkedHashMap::new, Collectors.toList()))
                .values().stream()
                .map(this::restore)
                .map(Optional::orElseThrow)
                .toList();
    }

    private Optional<InventoryReservation> restore(List<InventoryReservationRow> rows) {
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        InventoryReservationRow header = rows.getFirst();
        List<InventoryReservationLine> lines = rows.stream()
                .map(row -> {
                    if (row.skuId() == null || row.quantity() == null) {
                        throw new IllegalStateException("Inventory reservation line is missing");
                    }
                    return new InventoryReservationLine(new SkuId(row.skuId()), row.quantity());
                })
                .toList();
        InventoryReservationState state = switch (header.state()) {
            case "HELD" -> InventoryReservationState.HELD;
            case "COMMITTED" -> InventoryReservationState.COMMITTED;
            case "RELEASED" -> InventoryReservationState.RELEASED;
            case "SHIPPED" -> InventoryReservationState.SHIPPED;
            case "EXPIRED" -> InventoryReservationState.EXPIRED;
            default -> throw new IllegalStateException("Invalid stored inventory reservation state");
        };
        ReleaseReason releaseReason = switch (header.releaseReason()) {
            case null -> null;
            case "PRE_ORDER_COMPENSATION" -> ReleaseReason.PRE_ORDER_COMPENSATION;
            case "ORDER_CANCELLED" -> ReleaseReason.ORDER_CANCELLED;
            default -> throw new IllegalStateException("Invalid stored inventory reservation release reason");
        };
        return Optional.of(new InventoryReservation(
                new ReservationId(header.id()),
                new CheckoutId(header.checkoutId()),
                header.orderId() == null ? null : new OrderId(header.orderId()),
                state,
                lines,
                header.createdAt().toInstant(),
                header.expiresAt().toInstant(),
                header.version(),
                releaseReason));
    }
}
