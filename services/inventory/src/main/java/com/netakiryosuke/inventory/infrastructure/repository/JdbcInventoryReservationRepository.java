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
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcInventoryReservationRepository implements InventoryReservationRepository {
    private final InventoryReservationDao dao;
    private final DataSource dataSource;

    public JdbcInventoryReservationRepository(InventoryReservationDao dao, DataSource dataSource) {
        this.dao = dao;
        this.dataSource = dataSource;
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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<InventoryReservation> findByIdForUpdate(ReservationId reservationId) {
        requireWriteTransaction();
        return lockAndReload(reservationId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public InventoryReservation save(InventoryReservation reservation) {
        requireWriteTransaction();
        InventoryReservationState state = reservation.evaluatedState();
        InventoryReservationRow row = new InventoryReservationRow(
                reservation.id().value(), reservation.checkoutId().value(),
                reservation.orderId() == null ? null : reservation.orderId().value(),
                state.name(), reservation.createdAt().atOffset(ZoneOffset.UTC),
                reservation.expiresAt().atOffset(ZoneOffset.UTC), reservation.version(),
                reservation.releaseReason() == null ? null : reservation.releaseReason().name(), null, null);
        if (reservation.version() == 0) {
            if (state != InventoryReservationState.HELD
                    || !reservation.createdAt().equals(reservation.evaluatedAt())
                    || !reservation.createdAt().plusSeconds(900).equals(reservation.expiresAt())) {
                throw new IllegalArgumentException("Invalid initial inventory reservation");
            }
            requireOneRow(dao.insert(row));
            for (InventoryReservationLine line : reservation.lines()) {
                requireOneRow(dao.insertLine(reservation.id().value(), line.skuId().value(), line.quantity()));
            }
            return reservation;
        }
        InventoryReservation previous = lockAndReload(reservation.id())
                .orElseThrow(() -> new OptimisticLockingFailureException("Inventory reservation is absent"));
        if (previous.version() != reservation.version() - 1) {
            throw new OptimisticLockingFailureException("Inventory reservation version conflict");
        }
        InventoryReservation evaluated = previous.evaluate(reservation.evaluatedAt());
        InventoryReservation expected = switch (state) {
            case HELD -> evaluated.extend();
            case COMMITTED -> evaluated.commit(reservation.orderId());
            case RELEASED -> evaluated.release(reservation.releaseReason(), Optional.ofNullable(reservation.orderId()));
            default -> throw new IllegalArgumentException("Unsupported inventory reservation persistence change");
        };
        if (!Set.copyOf(expected.lines()).equals(Set.copyOf(reservation.lines()))
                || !expected.equals(new InventoryReservation(
                        reservation.id(), reservation.checkoutId(), reservation.orderId(), reservation.state(),
                        expected.lines(), reservation.createdAt(), reservation.expiresAt(), reservation.evaluatedAt(),
                        reservation.version(), reservation.releaseReason()))) {
            throw new IllegalArgumentException("Invalid inventory reservation persistence change");
        }
        requireOneRow(dao.update(row, previous.version()));
        return reservation;
    }

    private Optional<InventoryReservation> lockAndReload(ReservationId reservationId) {
        if (dao.lockById(reservationId.value()).isEmpty()) {
            return Optional.empty();
        }
        return restore(dao.selectById(reservationId.value()));
    }

    private void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !TransactionSynchronizationManager.hasResource(dataSource)) {
            throw new IllegalStateException("Inventory reservation requires an inventory write transaction");
        }
    }

    private static void requireOneRow(int rows) {
        if (rows != 1) {
            throw new OptimisticLockingFailureException("Unexpected inventory reservation row count");
        }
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
