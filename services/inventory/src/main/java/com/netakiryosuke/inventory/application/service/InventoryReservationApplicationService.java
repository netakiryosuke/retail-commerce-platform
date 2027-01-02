package com.netakiryosuke.inventory.application.service;

import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.entity.InventoryOperation;
import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.entity.InventoryReservationExtension;
import com.netakiryosuke.inventory.domain.repository.InventoryOperationRepository;
import com.netakiryosuke.inventory.domain.repository.InventoryRepository;
import com.netakiryosuke.inventory.domain.repository.InventoryReservationExtensionRepository;
import com.netakiryosuke.inventory.domain.repository.InventoryReservationRepository;
import com.netakiryosuke.inventory.domain.service.InventoryDomainService;
import com.netakiryosuke.inventory.domain.service.InventoryReservationDomainService;
import com.netakiryosuke.inventory.domain.valueobject.AttemptId;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.ExtensionId;
import com.netakiryosuke.inventory.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.inventory.domain.valueobject.InventoryOperationKind;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
import com.netakiryosuke.inventory.domain.valueobject.InventoryShortage;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReleaseReason;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import com.netakiryosuke.inventory.application.port.InventoryIdentifierGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryReservationApplicationService {
    private final InventoryRepository inventoryRepository;
    private final InventoryReservationRepository inventoryReservationRepository;
    private final InventoryReservationExtensionRepository inventoryReservationExtensionRepository;
    private final InventoryOperationRepository inventoryOperationRepository;
    private final InventoryDomainService inventoryDomainService;
    private final InventoryReservationDomainService inventoryReservationDomainService;
    private final Clock clock;
    private final ObjectProvider<InventoryIdentifierGenerator> inventoryIdentifierGenerator;

    public InventoryReservationApplicationService(InventoryRepository inventoryRepository,
            InventoryReservationRepository inventoryReservationRepository,
            InventoryReservationExtensionRepository inventoryReservationExtensionRepository,
            InventoryOperationRepository inventoryOperationRepository, InventoryDomainService inventoryDomainService,
            InventoryReservationDomainService inventoryReservationDomainService, Clock clock,
            ObjectProvider<InventoryIdentifierGenerator> inventoryIdentifierGenerator) {
        this.inventoryRepository = inventoryRepository;
        this.inventoryReservationRepository = inventoryReservationRepository;
        this.inventoryReservationExtensionRepository = inventoryReservationExtensionRepository;
        this.inventoryOperationRepository = inventoryOperationRepository;
        this.inventoryDomainService = inventoryDomainService;
        this.inventoryReservationDomainService = inventoryReservationDomainService;
        this.clock = clock;
        this.inventoryIdentifierGenerator = inventoryIdentifierGenerator;
    }

    @PreAuthorize("""
            isAuthenticated() and hasAuthority('SCOPE_ec.inventory.reserve') \
            and authentication instanceof T(com.netakiryosuke.inventory.configuration.InventoryM2mAuthentication)""")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InventoryReservation reserve(CheckoutId checkoutId, List<InventoryReservationLine> reservationLines,
            IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(checkoutId);
        List<InventoryReservationLine> lines = List.copyOf(reservationLines).stream()
                .sorted(Comparator.comparing(line -> line.skuId().value().toString())).toList();
        List<SkuId> skuIds = lines.stream().map(InventoryReservationLine::skuId).toList();
        inventoryDomainService.validateSkuIds(skuIds);
        String scope = clientScope();
        InventoryOperationKind kind = InventoryOperationKind.RESERVE;
        String keyHash = digest("inventory/key/v1", scope, kind.name(), idempotencyKey.value());
        String inputHash = digest("inventory/input/v1", kind.name(), checkoutId.value().toString(),
                lines.stream().map(line -> line.skuId().value() + ":" + line.quantity()).collect(Collectors.joining(",")));
        Optional<InventoryOperation> operation = inventoryOperationRepository.findByClientScopeAndOperationAndKeyHash(scope, kind, keyHash);
        if (operation.isPresent()) {
            InventoryOperation existing = operation.orElseThrow();
            existing.verifyInput(inputHash);
            InventoryReservation stored = loadResult(existing);
            if (!stored.checkoutId().equals(checkoutId) || !Set.copyOf(stored.lines()).equals(Set.copyOf(lines))) {
                throw new IllegalStateException("Inventory reservation result mismatch");
            }
            return new InventoryReservation(stored.id(), checkoutId, null, InventoryReservationState.HELD,
                    stored.lines(), stored.createdAt(), stored.createdAt().plusSeconds(900), stored.createdAt(), 0, null);
        }
        List<Inventory> inventories = inventoryRepository.findByIdsForUpdate(skuIds);
        if (inventoryReservationRepository.findByCheckoutId(checkoutId).isPresent()) {
            throw new IllegalStateException("Inventory checkout already reserved");
        }
        List<InventoryReservation> reservations = inventoryReservationRepository.findBySkuIds(skuIds);
        Instant evaluatedAt = now();
        List<InventoryShortage> shortages = inventoryReservationDomainService.findShortages(lines,
                inventoryDomainService.evaluateAvailabilities(skuIds, inventories, reservations, evaluatedAt), evaluatedAt);
        if (!shortages.isEmpty()) {
            throw new InventoryShortageException(shortages);
        }
        InventoryReservation reservation = new InventoryReservation(new ReservationId(nextId()),
                checkoutId, null, InventoryReservationState.HELD, lines, evaluatedAt,
                evaluatedAt.plusSeconds(900), evaluatedAt, 0, null);
        inventoryReservationRepository.save(reservation);
        inventoryOperationRepository.save(new InventoryOperation(scope, kind, keyHash, inputHash,
                reservation.id().value(), evaluatedAt));
        return reservation;
    }

    @PreAuthorize("""
            isAuthenticated() and hasAuthority('SCOPE_ec.inventory.extend') \
            and authentication instanceof T(com.netakiryosuke.inventory.configuration.InventoryM2mAuthentication)""")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InventoryReservationExtension extend(ReservationId reservationId, AttemptId paymentAttemptId,
            IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(reservationId);
        Objects.requireNonNull(paymentAttemptId);
        String scope = clientScope();
        InventoryOperationKind kind = InventoryOperationKind.EXTEND;
        String keyHash = digest("inventory/key/v1", scope, kind.name(), idempotencyKey.value());
        String inputHash = digest("inventory/input/v1", kind.name(), reservationId.value().toString(),
                paymentAttemptId.value().toString());
        Optional<InventoryOperation> operation = inventoryOperationRepository.findByClientScopeAndOperationAndKeyHash(scope, kind, keyHash);
        if (operation.isPresent()) {
            InventoryOperation existing = operation.orElseThrow();
            existing.verifyInput(inputHash);
            InventoryReservationExtension extension = inventoryReservationExtensionRepository
                    .findById(new ExtensionId(existing.resultRef())).orElseThrow();
            if (!extension.reservationId().equals(reservationId) || !extension.attemptId().equals(paymentAttemptId)) {
                throw new IllegalStateException("Inventory extension result mismatch");
            }
            return extension;
        }
        InventoryReservation reservation = lockReservation(reservationId);
        if (inventoryReservationExtensionRepository.findByReservationIdAndAttemptId(reservationId, paymentAttemptId).isPresent()) {
            throw new IllegalStateException("Inventory extension attempt already used");
        }
        Instant evaluatedAt = now();
        InventoryReservation evaluated = reservation.evaluate(evaluatedAt);
        InventoryReservation extended = evaluated.extend();
        boolean changed = extended.version() != evaluated.version();
        if (changed) {
            inventoryReservationRepository.save(extended);
        }
        InventoryReservationExtension extension = new InventoryReservationExtension(new ExtensionId(nextId()),
                reservationId, paymentAttemptId, extended.expiresAt(), evaluatedAt, changed);
        inventoryReservationExtensionRepository.save(extension);
        inventoryOperationRepository.save(new InventoryOperation(scope, kind, keyHash, inputHash,
                extension.id().value(), evaluatedAt));
        return extension;
    }

    @PreAuthorize("""
            isAuthenticated() and hasAuthority('SCOPE_ec.inventory.transition') \
            and hasAuthority('SCOPE_ec.inventory.commit') \
            and authentication instanceof T(com.netakiryosuke.inventory.configuration.InventoryM2mAuthentication)""")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InventoryReservation commit(ReservationId reservationId, OrderId orderId, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(reservationId);
        Objects.requireNonNull(orderId);
        String scope = clientScope();
        InventoryOperationKind kind = InventoryOperationKind.COMMIT;
        String keyHash = digest("inventory/key/v1", scope, kind.name(), idempotencyKey.value());
        String inputHash = digest("inventory/input/v1", kind.name(), reservationId.value().toString(), orderId.value().toString());
        Optional<InventoryOperation> operation = inventoryOperationRepository.findByClientScopeAndOperationAndKeyHash(scope, kind, keyHash);
        if (operation.isPresent()) {
            InventoryOperation existing = operation.orElseThrow();
            existing.verifyInput(inputHash);
            InventoryReservation stored = loadResult(existing);
            if (!stored.id().equals(reservationId) || !orderId.equals(stored.orderId())
                    || stored.state() != InventoryReservationState.COMMITTED) {
                throw new IllegalStateException("Inventory commit result requires reconciliation");
            }
            return stored.evaluate(existing.completedAt());
        }
        InventoryReservation reservation = lockReservation(reservationId);
        Instant evaluatedAt = now();
        InventoryReservation committed = reservation.evaluate(evaluatedAt).commit(orderId);
        inventoryReservationRepository.save(committed);
        inventoryOperationRepository.save(new InventoryOperation(scope, kind, keyHash, inputHash,
                reservationId.value(), evaluatedAt));
        return committed;
    }

    @PreAuthorize("""
            isAuthenticated() and hasAuthority('SCOPE_ec.inventory.transition') \
            and hasAuthority('SCOPE_ec.inventory.release') \
            and authentication instanceof T(com.netakiryosuke.inventory.configuration.InventoryM2mAuthentication)""")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InventoryReservation release(ReservationId reservationId, ReleaseReason releaseReason,
            Optional<OrderId> orderId, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(reservationId);
        Objects.requireNonNull(releaseReason);
        Objects.requireNonNull(orderId);
        String scope = clientScope();
        InventoryOperationKind kind = InventoryOperationKind.RELEASE;
        String keyHash = digest("inventory/key/v1", scope, kind.name(), idempotencyKey.value());
        String inputHash = digest("inventory/input/v1", kind.name(), reservationId.value().toString(),
                releaseReason.name(), orderId.map(value -> value.value().toString()).orElse(""));
        Optional<InventoryOperation> operation = inventoryOperationRepository.findByClientScopeAndOperationAndKeyHash(scope, kind, keyHash);
        if (operation.isPresent()) {
            InventoryOperation existing = operation.orElseThrow();
            existing.verifyInput(inputHash);
            InventoryReservation stored = loadResult(existing);
            if (!stored.id().equals(reservationId)) {
                throw new IllegalStateException("Inventory release result mismatch");
            }
            InventoryReservation evaluated = stored.evaluate(existing.completedAt());
            if (evaluated.state() != InventoryReservationState.RELEASED
                    && evaluated.state() != InventoryReservationState.EXPIRED) {
                throw new IllegalStateException("Inventory release result requires reconciliation");
            }
            return evaluated.release(releaseReason, orderId.orElse(null));
        }
        InventoryReservation reservation = lockReservation(reservationId);
        Instant evaluatedAt = now();
        InventoryReservation evaluated = reservation.evaluate(evaluatedAt);
        InventoryReservation released = evaluated.release(releaseReason, orderId.orElse(null));
        if (released.version() != evaluated.version()) {
            inventoryReservationRepository.save(released);
        }
        inventoryOperationRepository.save(new InventoryOperation(scope, kind, keyHash, inputHash,
                reservationId.value(), evaluatedAt));
        return released;
    }

    private InventoryReservation lockReservation(ReservationId reservationId) {
        InventoryReservation previous = inventoryReservationRepository.findById(reservationId).orElseThrow();
        List<SkuId> skuIds = previous.lines().stream().map(InventoryReservationLine::skuId).toList();
        if (inventoryRepository.findByIdsForUpdate(skuIds).size() != skuIds.size()) {
            throw new IllegalStateException("Inventory reservation balances missing");
        }
        return inventoryReservationRepository.findByIdForUpdate(reservationId).orElseThrow();
    }

    private InventoryReservation loadResult(InventoryOperation operation) {
        return inventoryReservationRepository.findById(new ReservationId(operation.resultRef())).orElseThrow();
    }

    private String clientScope() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private UUID nextId() {
        InventoryIdentifierGenerator generator = inventoryIdentifierGenerator.getIfAvailable();
        if (generator == null) {
            throw new IllegalStateException("Inventory identifier generator is not configured");
        }
        UUID id = generator.generate();
        if (id == null || id.version() != 7 || id.variant() != 2) {
            throw new IllegalStateException("Invalid inventory identifier");
        }
        return id;
    }

    private String digest(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
