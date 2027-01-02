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
import com.netakiryosuke.inventory.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.inventory.domain.valueobject.InventoryOperationKind;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReleaseReason;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import com.netakiryosuke.inventory.application.port.InventoryIdentifierGenerator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import org.assertj.core.api.Assertions;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

class InventoryReservationApplicationServiceTest {
    private static final Instant CREATED_AT = Instant.parse("2027-01-01T00:00:00Z");
    private final InventoryRepository inventories = Mockito.mock(InventoryRepository.class);
    private final InventoryReservationRepository reservations = Mockito.mock(InventoryReservationRepository.class);
    private final InventoryReservationExtensionRepository extensions = Mockito.mock(InventoryReservationExtensionRepository.class);
    private final InventoryOperationRepository operations = Mockito.mock(InventoryOperationRepository.class);
    private final SkuId skuId = new SkuId(UUID.randomUUID());
    private final ReservationId reservationId = new ReservationId(UUID.randomUUID());
    private final CheckoutId checkoutId = new CheckoutId(UUID.randomUUID());
    private final OrderId orderId = new OrderId(UUID.randomUUID());
    private final AttemptId attemptId = new AttemptId(UUID.randomUUID());
    private final IdempotencyKey key = new IdempotencyKey("test-idempotency-key");
    private final InventoryReservation held = new InventoryReservation(reservationId, checkoutId, null,
            InventoryReservationState.HELD, List.of(new InventoryReservationLine(skuId, 2)),
            CREATED_AT, CREATED_AT.plusSeconds(900), 0, null);

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "ec-inventory", "", List.of()));
        Mockito.when(reservations.findById(reservationId)).thenReturn(Optional.of(held));
        Mockito.when(reservations.findByIdForUpdate(reservationId)).thenReturn(Optional.of(held));
        Mockito.when(inventories.findByIdsForUpdate(List.of(skuId))).thenReturn(List.of(Mockito.mock(Inventory.class)));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private InventoryReservationApplicationService serviceAt(Instant now) {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("idGenerator", (InventoryIdentifierGenerator) () ->
                UUID.fromString("01942d00-0000-7000-8000-000000000001"));
        return new InventoryReservationApplicationService(inventories, reservations, extensions, operations,
                new InventoryDomainService(), new InventoryReservationDomainService(), Clock.fixed(now, ZoneOffset.UTC),
                beanFactory.getBeanProvider(InventoryIdentifierGenerator.class));
    }

    @Test
    @DisplayName("残り五分を満たす期限延長は不変結果を保存し再送でも再計算しない")
    void extendsAndReplaysFirstResult() {
        // Given
        Instant now = CREATED_AT.plusSeconds(800);
        InventoryReservationApplicationService service = serviceAt(now);
        ArgumentCaptor<InventoryOperation> saved = ArgumentCaptor.forClass(InventoryOperation.class);

        // When
        InventoryReservationExtension extension = service.extend(reservationId, attemptId, key);
        Mockito.verify(operations).save(saved.capture());
        Mockito.when(operations.findByClientScopeAndOperationAndKeyHash(ArgumentMatchers.eq("ec-inventory"), ArgumentMatchers.eq(InventoryOperationKind.EXTEND), ArgumentMatchers.any()))
                .thenReturn(Optional.of(saved.getValue()));
        Mockito.when(extensions.findById(extension.id())).thenReturn(Optional.of(extension));
        InventoryReservationExtension replay = serviceAt(now.plusSeconds(500)).extend(reservationId, attemptId, key);

        // Then
        Assertions.assertThat(extension.effectiveExpiresAt()).isEqualTo(now.plusSeconds(300));
        Assertions.assertThat(extension.extended()).isTrue();
        Assertions.assertThat(extension.id().value().version()).isEqualTo(7);
        Assertions.assertThat(replay).isEqualTo(extension);
        Mockito.verify(extensions, Mockito.times(1)).save(extension);
        Mockito.verify(reservations, Mockito.times(1)).findByIdForUpdate(reservationId);
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                service.extend(reservationId, new AttemptId(UUID.randomUUID()), key));
    }

    @Test
    @DisplayName("有効期限境界では正式引当を禁止して操作成功を記録しない")
    void rejectsCommitAtExpiry() {
        // Given
        InventoryReservationApplicationService service = serviceAt(held.expiresAt());

        // When
        Assertions.assertThatIllegalStateException().isThrownBy(() -> service.commit(reservationId, orderId, key));

        // Then
        Mockito.verify(reservations, Mockito.never()).save(ArgumentMatchers.any());
        Mockito.verify(operations, Mockito.never()).save(ArgumentMatchers.any());
    }

    @Test
    @DisplayName("未成立補償は解放を一度だけ確定する")
    void releasesHeldReservation() {
        // Given
        InventoryReservationApplicationService service = serviceAt(CREATED_AT.plusSeconds(1));

        // When
        InventoryReservation released = service.release(reservationId, ReleaseReason.PRE_ORDER_COMPENSATION,
                Optional.empty(), key);

        // Then
        Assertions.assertThat(released.state()).isEqualTo(InventoryReservationState.RELEASED);
        Assertions.assertThat(released.version()).isEqualTo(1);
        Assertions.assertThat(released.holdsStock()).isFalse();
        Mockito.verify(reservations).save(released);
        Mockito.verify(operations).save(ArgumentMatchers.any());
    }
}
