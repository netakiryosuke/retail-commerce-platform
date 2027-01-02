package com.netakiryosuke.inventory.configuration;

import com.netakiryosuke.inventory.application.service.InventoryApplicationService;
import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.repository.InventoryRepository;
import com.netakiryosuke.inventory.domain.repository.InventoryReservationRepository;
import com.netakiryosuke.inventory.domain.service.InventoryDomainService;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAvailability;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.EnableTransactionManagement;

class InventoryApplicationServiceTest {
    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("実ApplicationServiceのプロキシで認可し同一読取TX内の一括読取・単一Clock評価を行う")
    void searchesWithinOneReadTransaction() {
        // Given
        InventoryRepository inventoryRepository = Mockito.mock(InventoryRepository.class);
        InventoryReservationRepository reservationRepository = Mockito.mock(InventoryReservationRepository.class);
        Clock clock = Mockito.mock(Clock.class);
        PlatformTransactionManager transactionManager = Mockito.mock(PlatformTransactionManager.class);
        TransactionStatus transactionStatus = Mockito.mock(TransactionStatus.class);
        SkuId first = new SkuId(UUID.randomUUID());
        SkuId second = new SkuId(UUID.randomUUID());
        List<SkuId> skuIds = List.of(first, second);
        Instant now = Instant.parse("2027-01-01T00:00:00.123456789Z");
        Instant evaluatedAt = Instant.parse("2027-01-01T00:00:00.123456Z");
        Mockito.when(inventoryRepository.findByIds(skuIds)).thenReturn(List.of(new Inventory(first, 8, 0, evaluatedAt)));
        Mockito.when(reservationRepository.findBySkuIds(skuIds)).thenReturn(List.of());
        Mockito.when(clock.instant()).thenReturn(now);
        Mockito.when(transactionManager.getTransaction(Mockito.any())).thenReturn(transactionStatus);
        SecurityContextHolder.getContext().setAuthentication(new InventoryM2mAuthentication());

        try (AnnotationConfigApplicationContext context = context(inventoryRepository, reservationRepository, clock,
                transactionManager)) {
            InventoryApplicationService service = context.getBean(InventoryApplicationService.class);
            // When
            List<InventoryAvailability> result = service.searchAvailabilities(skuIds);
            // Then
            Assertions.assertThat(result).containsExactly(new InventoryAvailability(first, 8, evaluatedAt),
                    InventoryAvailability.unregistered(second, evaluatedAt));
            ArgumentCaptor<TransactionDefinition> transaction = ArgumentCaptor.forClass(TransactionDefinition.class);
            InOrder order = Mockito.inOrder(transactionManager, inventoryRepository, reservationRepository, clock);
            order.verify(transactionManager).getTransaction(transaction.capture());
            order.verify(inventoryRepository).findByIds(skuIds);
            order.verify(reservationRepository).findBySkuIds(skuIds);
            order.verify(clock).instant();
            order.verify(transactionManager).commit(transactionStatus);
            order.verifyNoMoreInteractions();
            Assertions.assertThat(transaction.getValue().isReadOnly()).isTrue();
            Assertions.assertThat(transaction.getValue().getIsolationLevel())
                    .isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        }
    }

    @Test
    @DisplayName("匿名・同scope別認証・無効化済み専用認証を業務TXとDBより前に拒否する")
    void rejectsOtherAuthenticationBeforeTransaction() {
        // Given
        InventoryRepository inventoryRepository = Mockito.mock(InventoryRepository.class);
        InventoryReservationRepository reservationRepository = Mockito.mock(InventoryReservationRepository.class);
        Clock clock = Mockito.mock(Clock.class);
        PlatformTransactionManager transactionManager = Mockito.mock(PlatformTransactionManager.class);
        List<SkuId> skuIds = List.of(new SkuId(UUID.randomUUID()));
        Jwt jwt = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-subject").build();
        JwtAuthenticationToken generic = new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority("SCOPE_ec.inventory.read")));
        InventoryM2mAuthentication invalidated = new InventoryM2mAuthentication();
        invalidated.setAuthenticated(false);

        try (AnnotationConfigApplicationContext context = context(inventoryRepository, reservationRepository, clock,
                transactionManager)) {
            InventoryApplicationService service = context.getBean(InventoryApplicationService.class);
            // When・Then
            Assertions.assertThatExceptionOfType(AuthenticationCredentialsNotFoundException.class)
                    .isThrownBy(() -> service.searchAvailabilities(skuIds));
            SecurityContextHolder.getContext().setAuthentication(generic);
            Assertions.assertThatExceptionOfType(AccessDeniedException.class)
                    .isThrownBy(() -> service.searchAvailabilities(skuIds));
            SecurityContextHolder.getContext().setAuthentication(invalidated);
            Assertions.assertThatExceptionOfType(AccessDeniedException.class)
                    .isThrownBy(() -> service.searchAvailabilities(skuIds));
            Mockito.verifyNoInteractions(transactionManager, inventoryRepository, reservationRepository, clock);
        }
    }

    @Test
    @DisplayName("重複SKUをDB読取・採時より前に拒否する")
    void rejectsDuplicateTargetsBeforeReading() {
        // Given
        InventoryRepository inventoryRepository = Mockito.mock(InventoryRepository.class);
        InventoryReservationRepository reservationRepository = Mockito.mock(InventoryReservationRepository.class);
        Clock clock = Mockito.mock(Clock.class);
        PlatformTransactionManager transactionManager = Mockito.mock(PlatformTransactionManager.class);
        TransactionStatus transactionStatus = Mockito.mock(TransactionStatus.class);
        Mockito.when(transactionManager.getTransaction(Mockito.any())).thenReturn(transactionStatus);
        SkuId skuId = new SkuId(UUID.randomUUID());
        SecurityContextHolder.getContext().setAuthentication(new InventoryM2mAuthentication());
        try (AnnotationConfigApplicationContext context = context(inventoryRepository, reservationRepository, clock,
                transactionManager)) {
            InventoryApplicationService service = context.getBean(InventoryApplicationService.class);
            // When・Then
            Assertions.assertThatIllegalArgumentException()
                    .isThrownBy(() -> service.searchAvailabilities(List.of(skuId, skuId)));
            Mockito.verifyNoInteractions(inventoryRepository, reservationRepository, clock);
            Mockito.verify(transactionManager).rollback(transactionStatus);
        }
    }

    private AnnotationConfigApplicationContext context(InventoryRepository inventoryRepository,
            InventoryReservationRepository reservationRepository, Clock clock, PlatformTransactionManager transactionManager) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean(InventoryRepository.class, () -> inventoryRepository);
        context.registerBean(InventoryReservationRepository.class, () -> reservationRepository);
        context.registerBean(Clock.class, () -> clock);
        context.registerBean(PlatformTransactionManager.class, () -> transactionManager);
        context.register(TestConfiguration.class);
        context.refresh();
        return context;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @EnableTransactionManagement
    @Import({InventoryApplicationService.class, InventoryDomainService.class})
    static class TestConfiguration {
    }
}
