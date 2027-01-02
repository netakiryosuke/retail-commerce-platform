package com.netakiryosuke.mockpsp.configuration;

import com.netakiryosuke.mockpsp.application.exception.MockVerificationNotFoundException;
import com.netakiryosuke.mockpsp.application.exception.PaymentCustomerNotFoundException;
import com.netakiryosuke.mockpsp.application.exception.PaymentMethodNotFoundException;
import com.netakiryosuke.mockpsp.application.service.PaymentCustomerApplicationService;
import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.repository.MockVerificationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;

@SpringJUnitConfig(PaymentCustomerMethodSecurityTest.TestConfiguration.class)
class PaymentCustomerMethodSecurityTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String ISSUER = "https://example.invalid/realms/m2m";
    private static final String MERCHANT = "fixture-merchant";
    private static final PaymentCustomerId CUSTOMER_ID =
            new PaymentCustomerId(UUID.fromString("00000000-0000-7000-8000-000000000001"));
    private static final MerchantCustomerReference REFERENCE =
            new MerchantCustomerReference(UUID.fromString("00000000-0000-7000-8000-000000000002"));

    @Autowired
    private PaymentCustomerApplicationService service;

    @Autowired
    private PaymentCustomerRepository repository;

    @Autowired
    private MockVerificationRepository mockVerificationRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void prepare() {
        Mockito.reset(repository, mockVerificationRepository, transactionManager);
        Mockito.when(transactionManager.getTransaction(ArgumentMatchers.any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("商店内の顧客参照検索とID照会は同じDomain集約を読取専用TXで返す")
    void returnsMerchantCustomer() {
        // Given
        authenticate("psp.customer.read");
        PaymentCustomer expected = PaymentCustomer.register(CUSTOMER_ID, MERCHANT, REFERENCE)
                .registerPaymentMethod(new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003")),
                        MockInstrumentCode.MOCK_VISA, NOW);
        Mockito.when(repository.findByMerchantIdAndMerchantCustomerReference(MERCHANT, REFERENCE)).thenReturn(Optional.of(expected));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.of(expected));
        // When
        List<PaymentCustomer> search = service.search(REFERENCE);
        PaymentCustomer lookup = service.lookup(CUSTOMER_ID);
        // Then
        Assertions.assertThat(search).containsExactly(expected);
        Assertions.assertThat(lookup).isEqualTo(expected);
        Mockito.verify(repository).findByMerchantIdAndMerchantCustomerReference(MERCHANT, REFERENCE);
        Mockito.verify(repository).findByMerchantIdAndId(MERCHANT, CUSTOMER_ID);
        Mockito.verifyNoMoreInteractions(repository);
        Mockito.verify(transactionManager, Mockito.times(2)).getTransaction(ArgumentMatchers.argThat(
                definition -> definition.isReadOnly()
                        && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("未観測顧客の参照検索は空一覧としID照会では不在を返す")
    void returnsNotObserved() {
        // Given
        authenticate("psp.customer.read");
        Mockito.when(repository.findByMerchantIdAndMerchantCustomerReference(MERCHANT, REFERENCE)).thenReturn(Optional.empty());
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.empty());
        // When
        List<PaymentCustomer> search = service.search(REFERENCE);
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(CUSTOMER_ID));
        // Then
        Assertions.assertThat(search).isEmpty();
        Assertions.assertThat(failure).isExactlyInstanceOf(PaymentCustomerNotFoundException.class)
                .hasMessage("Payment customer not found");
        Mockito.verify(repository).findByMerchantIdAndMerchantCustomerReference(MERCHANT, REFERENCE);
        Mockito.verify(repository).findByMerchantIdAndId(MERCHANT, CUSTOMER_ID);
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("商店・顧客ID・顧客参照が一致しないRepository結果を固定例外で拒否する")
    void rejectsMismatchedCustomer() {
        // Given
        authenticate("psp.customer.read");
        PaymentCustomer own = PaymentCustomer.register(CUSTOMER_ID, MERCHANT, REFERENCE);
        PaymentCustomer foreign = PaymentCustomer.register(CUSTOMER_ID, "other-merchant", REFERENCE);
        PaymentCustomerId otherId = new PaymentCustomerId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        MerchantCustomerReference otherReference = new MerchantCustomerReference(UUID.randomUUID());
        Mockito.when(repository.findByMerchantIdAndMerchantCustomerReference(MERCHANT, REFERENCE)).thenReturn(Optional.of(foreign));
        Mockito.when(repository.findByMerchantIdAndMerchantCustomerReference(MERCHANT, otherReference)).thenReturn(Optional.of(own));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.of(foreign));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, otherId)).thenReturn(Optional.of(own));
        // When
        Throwable foreignSearch = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable wrongReference = Assertions.catchThrowable(() -> service.search(otherReference));
        Throwable foreignLookup = Assertions.catchThrowable(() -> service.lookup(CUSTOMER_ID));
        Throwable wrongId = Assertions.catchThrowable(() -> service.lookup(otherId));
        // Then
        Assertions.assertThat(foreignSearch).isExactlyInstanceOf(IllegalStateException.class).hasMessage("Stored payment customer scope mismatch");
        Assertions.assertThat(wrongReference).isExactlyInstanceOf(IllegalStateException.class).hasMessage("Stored payment customer scope mismatch");
        Assertions.assertThat(foreignLookup).isExactlyInstanceOf(IllegalStateException.class).hasMessage("Stored payment customer scope mismatch");
        Assertions.assertThat(wrongId).isExactlyInstanceOf(IllegalStateException.class).hasMessage("Stored payment customer scope mismatch");
    }

    @Test
    @DisplayName("復元証跡の不整合を顧客未観測に置き換えない")
    void doesNotTreatInvalidStoredCustomerAsMissing() {
        // Given
        authenticate("psp.customer.read");
        Mockito.when(repository.findByMerchantIdAndMerchantCustomerReference(MERCHANT, REFERENCE))
                .thenThrow(new IllegalStateException("Stored payment customer scope mismatch"));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID))
                .thenThrow(new IllegalArgumentException("Invalid payment method membership"));
        // When
        Throwable search = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable lookup = Assertions.catchThrowable(() -> service.lookup(CUSTOMER_ID));
        // Then
        Assertions.assertThat(search).isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("Stored payment customer scope mismatch");
        Assertions.assertThat(lookup).isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid payment method membership");
        Mockito.verify(repository).findByMerchantIdAndMerchantCustomerReference(MERCHANT, REFERENCE);
        Mockito.verify(repository).findByMerchantIdAndId(MERCHANT, CUSTOMER_ID);
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("未認証・別操作scope・別認証型は顧客照会と検索のTX開始前に拒否する")
    void deniesBeforeTransaction() {
        // Given
        // When
        Throwable unauthenticatedSearch = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable unauthenticatedLookup = Assertions.catchThrowable(() -> service.lookup(CUSTOMER_ID));
        authenticate("psp.customer.write");
        Throwable writeOnlySearch = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable writeOnlyLookup = Assertions.catchThrowable(() -> service.lookup(CUSTOMER_ID));
        authenticate("psp.method.read");
        Throwable methodOnlySearch = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable methodOnlyLookup = Assertions.catchThrowable(() -> service.lookup(CUSTOMER_ID));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.customer.read"))));
        Throwable genericSearch = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable genericLookup = Assertions.catchThrowable(() -> service.lookup(CUSTOMER_ID));
        // Then
        Assertions.assertThat(unauthenticatedSearch).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(unauthenticatedLookup).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(List.of(writeOnlySearch, writeOnlyLookup, methodOnlySearch, methodOnlyLookup,
                genericSearch, genericLookup)).allSatisfy(failure -> Assertions.assertThat(failure).isInstanceOf(AccessDeniedException.class));
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("支払手段検索は有効・無効の所有手段をIDの安定順で取得し全件数を維持する")
    void searchesOwnedPaymentMethods() {
        // Given
        authenticate("psp.method.read");
        PaymentMethodId firstId = new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003"));
        PaymentMethodId secondId = new PaymentMethodId(UUID.fromString("80000000-0000-7000-8000-000000000004"));
        PaymentCustomer customer = PaymentCustomer.register(CUSTOMER_ID, MERCHANT, REFERENCE)
                .registerPaymentMethod(secondId, MockInstrumentCode.MOCK_VISA, NOW)
                .registerPaymentMethod(firstId, MockInstrumentCode.MOCK_MASTERCARD, NOW)
                .deactivatePaymentMethod(secondId);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.of(customer));
        // When
        Page<PaymentMethod> first = service.searchMethods(CUSTOMER_ID, PageRequest.of(0, 1));
        Page<PaymentMethod> second = service.searchMethods(CUSTOMER_ID, PageRequest.of(1, 1));
        Page<PaymentMethod> beyond = service.searchMethods(CUSTOMER_ID, PageRequest.of(Integer.MAX_VALUE, 100));
        // Then
        Assertions.assertThat(first.getContent()).containsExactly(customer.lookupPaymentMethod(firstId));
        Assertions.assertThat(first.getContent().getFirst().state()).isEqualTo(PaymentMethodState.ACTIVE);
        Assertions.assertThat(first.getTotalElements()).isEqualTo(2);
        Assertions.assertThat(first.getTotalPages()).isEqualTo(2);
        Assertions.assertThat(second.getContent()).containsExactly(customer.lookupPaymentMethod(secondId));
        Assertions.assertThat(second.getContent().getFirst().state()).isEqualTo(PaymentMethodState.INACTIVE);
        Assertions.assertThat(second.getNumber()).isEqualTo(1);
        Assertions.assertThat(second.getTotalElements()).isEqualTo(2);
        Assertions.assertThat(beyond.getContent()).isEmpty();
        Assertions.assertThat(beyond.getTotalElements()).isEqualTo(2);
        Mockito.verify(repository, Mockito.times(3)).findByMerchantIdAndId(MERCHANT, CUSTOMER_ID);
        Mockito.verifyNoMoreInteractions(repository);
        Mockito.verify(transactionManager, Mockito.times(3)).getTransaction(ArgumentMatchers.argThat(
                definition -> definition.isReadOnly()
                        && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("手段なしの商店内顧客を空ページにし、未観測顧客と区別する")
    void distinguishesEmptyMethodsFromMissingCustomer() {
        // Given
        authenticate("psp.method.read");
        PaymentCustomer empty = PaymentCustomer.register(CUSTOMER_ID, MERCHANT, REFERENCE);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.of(empty), Optional.empty());
        PageRequest page = PageRequest.of(0, 20);
        // When
        Page<PaymentMethod> observed = service.searchMethods(CUSTOMER_ID, page);
        Throwable missing = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, page));
        // Then
        Assertions.assertThat(observed.getContent()).isEmpty();
        Assertions.assertThat(observed.getTotalElements()).isZero();
        Assertions.assertThat(observed.getTotalPages()).isZero();
        Assertions.assertThat(missing).isExactlyInstanceOf(PaymentCustomerNotFoundException.class)
                .hasMessage("Payment customer not found");
    }

    @Test
    @DisplayName("別商店・別顧客のRepository結果をページとして返さない")
    void rejectsMismatchedCustomerForMethodSearch() {
        // Given
        authenticate("psp.method.read");
        PaymentCustomer foreign = PaymentCustomer.register(CUSTOMER_ID, "other-merchant", REFERENCE);
        PaymentCustomerId otherId = new PaymentCustomerId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        PaymentCustomer other = PaymentCustomer.register(otherId, MERCHANT, REFERENCE);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.of(foreign), Optional.of(other));
        PageRequest page = PageRequest.of(0, 20);
        // When
        Throwable merchantFailure = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, page));
        Throwable idFailure = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, page));
        // Then
        Assertions.assertThat(merchantFailure).isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("Stored payment customer scope mismatch");
        Assertions.assertThat(idFailure).isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("Stored payment customer scope mismatch");
    }

    @Test
    @DisplayName("未指定、無制限、100件超過、任意sortのページ指定をRepository呼出し前に拒否する")
    void rejectsInvalidMethodSearchPage() {
        // Given
        authenticate("psp.method.read");
        // When
        Throwable missing = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, null));
        Throwable unpaged = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, Pageable.unpaged()));
        Throwable oversized = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, PageRequest.of(0, 101)));
        Throwable sorted = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, PageRequest.of(0, 20, Sort.by("brand"))));
        // Then
        Assertions.assertThat(List.of(missing, unpaged, oversized, sorted)).allSatisfy(
                failure -> Assertions.assertThat(failure).isExactlyInstanceOf(IllegalArgumentException.class));
        Mockito.verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("支払手段検索は未認証・顧客照会・手段登録のみscope・別認証型をTX前に拒否する")
    void deniesMethodSearchBeforeTransaction() {
        // Given
        PageRequest page = PageRequest.of(0, 20);
        // When
        Throwable unauthenticated = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, page));
        authenticate("psp.customer.read");
        Throwable customerRead = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, page));
        authenticate("psp.method.write");
        Throwable methodWrite = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, page));
        authenticate("psp.method.verify");
        Throwable methodVerify = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, page));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.method.read"))));
        Throwable wrongType = Assertions.catchThrowable(() -> service.searchMethods(CUSTOMER_ID, page));
        // Then
        Assertions.assertThat(unauthenticated).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(List.of(customerRead, methodWrite, methodVerify, wrongType)).allSatisfy(
                failure -> Assertions.assertThat(failure).isInstanceOf(AccessDeniedException.class));
        Mockito.verifyNoInteractions(repository, mockVerificationRepository, transactionManager);
    }

    @Test
    @DisplayName("支払手段照会は認証済み商店の指定顧客に属する有効・無効手段を読取専用TXで返す")
    void returnsOwnedPaymentMethod() {
        // Given
        authenticate("psp.method.read");
        PaymentMethodId methodId = new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003"));
        PaymentCustomer active = PaymentCustomer.register(CUSTOMER_ID, MERCHANT, REFERENCE)
                .registerPaymentMethod(methodId, MockInstrumentCode.MOCK_VISA, NOW);
        PaymentCustomer inactive = active.deactivatePaymentMethod(methodId);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.of(active), Optional.of(inactive));
        // When
        PaymentMethod activeMethod = service.lookupMethod(CUSTOMER_ID, methodId);
        PaymentMethod inactiveMethod = service.lookupMethod(CUSTOMER_ID, methodId);
        // Then
        Assertions.assertThat(activeMethod).isEqualTo(active.lookupPaymentMethod(methodId));
        Assertions.assertThat(activeMethod.state()).isEqualTo(PaymentMethodState.ACTIVE);
        Assertions.assertThat(inactiveMethod).isEqualTo(inactive.lookupPaymentMethod(methodId));
        Assertions.assertThat(inactiveMethod.state()).isEqualTo(PaymentMethodState.INACTIVE);
        Mockito.verify(repository, Mockito.times(2)).findByMerchantIdAndId(MERCHANT, CUSTOMER_ID);
        Mockito.verifyNoMoreInteractions(repository);
        Mockito.verify(transactionManager, Mockito.times(2)).getTransaction(ArgumentMatchers.argThat(
                definition -> definition.isReadOnly()
                        && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("顧客未観測と他顧客に属する支払手段の指定は同じ未観測結果で拒否する")
    void rejectsMissingOrUnownedPaymentMethod() {
        // Given
        authenticate("psp.method.read");
        PaymentMethodId methodId = new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003"));
        PaymentCustomer empty = PaymentCustomer.register(CUSTOMER_ID, MERCHANT, REFERENCE);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.empty(), Optional.of(empty));
        // When
        Throwable missingCustomer = Assertions.catchThrowable(() -> service.lookupMethod(CUSTOMER_ID, methodId));
        Throwable missingMethod = Assertions.catchThrowable(() -> service.lookupMethod(CUSTOMER_ID, methodId));
        // Then
        Assertions.assertThat(missingCustomer).isExactlyInstanceOf(PaymentMethodNotFoundException.class)
                .hasMessage("Payment method not found");
        Assertions.assertThat(missingMethod).isExactlyInstanceOf(PaymentMethodNotFoundException.class)
                .hasMessage("Payment method not found");
        Mockito.verify(repository, Mockito.times(2)).findByMerchantIdAndId(MERCHANT, CUSTOMER_ID);
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("支払手段照会は指定と異なる商店・顧客の集約を返却しない")
    void rejectsMismatchedCustomerForPaymentMethod() {
        // Given
        authenticate("psp.method.read");
        PaymentMethodId methodId = new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003"));
        PaymentCustomerId otherId = new PaymentCustomerId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        PaymentCustomer foreign = PaymentCustomer.register(CUSTOMER_ID, "other-merchant", REFERENCE)
                .registerPaymentMethod(methodId, MockInstrumentCode.MOCK_VISA, NOW);
        PaymentCustomer other = PaymentCustomer.register(otherId, MERCHANT, REFERENCE)
                .registerPaymentMethod(methodId, MockInstrumentCode.MOCK_VISA, NOW);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.of(foreign), Optional.of(other));
        // When
        Throwable merchantFailure = Assertions.catchThrowable(() -> service.lookupMethod(CUSTOMER_ID, methodId));
        Throwable idFailure = Assertions.catchThrowable(() -> service.lookupMethod(CUSTOMER_ID, methodId));
        // Then
        Assertions.assertThat(merchantFailure).isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("Stored payment customer scope mismatch");
        Assertions.assertThat(idFailure).isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("Stored payment customer scope mismatch");
    }

    @Test
    @DisplayName("支払手段照会は未認証・顧客照会・手段登録のみscope・別認証型をTX前に拒否する")
    void deniesPaymentMethodLookupBeforeTransaction() {
        // Given
        PaymentMethodId methodId = new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003"));
        // When
        Throwable unauthenticated = Assertions.catchThrowable(() -> service.lookupMethod(CUSTOMER_ID, methodId));
        authenticate("psp.customer.read");
        Throwable customerRead = Assertions.catchThrowable(() -> service.lookupMethod(CUSTOMER_ID, methodId));
        authenticate("psp.method.write");
        Throwable methodWrite = Assertions.catchThrowable(() -> service.lookupMethod(CUSTOMER_ID, methodId));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.method.read"))));
        Throwable wrongType = Assertions.catchThrowable(() -> service.lookupMethod(CUSTOMER_ID, methodId));
        // Then
        Assertions.assertThat(unauthenticated).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(customerRead).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(methodWrite).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(wrongType).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("確認状態照会は専用scopeと認証商店に限定し未使用・使用済みDomainを読取専用TXで返す")
    void returnsOwnedVerification() {
        // Given
        authenticate("psp.method.verify");
        VerificationId id = new VerificationId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        PaymentMethodId methodId = new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003"));
        MockVerification unused = MockVerification.issue(id, new OperationDigest("a".repeat(64)), "fixture-key", methodId, NOW);
        MockVerification used = unused.consume(methodId, NOW);
        Mockito.when(mockVerificationRepository.findByMerchantIdAndId(MERCHANT, id)).thenReturn(Optional.of(unused), Optional.of(used));
        // When
        MockVerification observedUnused = service.lookupVerification(id);
        MockVerification observedUsed = service.lookupVerification(id);
        // Then
        Assertions.assertThat(observedUnused).isEqualTo(unused);
        Assertions.assertThat(observedUnused.usedAt()).isNull();
        Assertions.assertThat(observedUsed).isEqualTo(used);
        Assertions.assertThat(observedUsed.usedAt()).isEqualTo(NOW);
        Mockito.verify(mockVerificationRepository, Mockito.times(2)).findByMerchantIdAndId(MERCHANT, id);
        Mockito.verifyNoMoreInteractions(mockVerificationRepository);
        Mockito.verifyNoInteractions(repository);
        Mockito.verify(transactionManager, Mockito.times(2)).getTransaction(ArgumentMatchers.argThat(
                definition -> definition.isReadOnly()
                        && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("確認状態照会は商店内に存在しないIDを固定の未観測例外で拒否する")
    void rejectsUnobservedVerification() {
        // Given
        authenticate("psp.method.verify");
        VerificationId id = new VerificationId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        Mockito.when(mockVerificationRepository.findByMerchantIdAndId(MERCHANT, id)).thenReturn(Optional.empty());
        // When
        Throwable missing = Assertions.catchThrowable(() -> service.lookupVerification(id));
        // Then
        Assertions.assertThat(missing).isExactlyInstanceOf(MockVerificationNotFoundException.class)
                .hasMessage("Mock verification not found");
        Mockito.verify(mockVerificationRepository).findByMerchantIdAndId(MERCHANT, id);
        Mockito.verifyNoMoreInteractions(mockVerificationRepository);
        Mockito.verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("確認状態照会は指定IDと異なるRepository結果を拒否する")
    void rejectsMismatchedVerificationId() {
        // Given
        authenticate("psp.method.verify");
        VerificationId id = new VerificationId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        VerificationId otherId = new VerificationId(UUID.fromString("00000000-0000-7000-8000-000000000005"));
        PaymentMethodId methodId = new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003"));
        MockVerification other = MockVerification.issue(otherId, new OperationDigest("a".repeat(64)), "fixture-key", methodId, NOW);
        Mockito.when(mockVerificationRepository.findByMerchantIdAndId(MERCHANT, id)).thenReturn(Optional.of(other));
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookupVerification(id));
        // Then
        Assertions.assertThat(failure).isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("Stored verification scope mismatch");
        Mockito.verify(mockVerificationRepository).findByMerchantIdAndId(MERCHANT, id);
        Mockito.verifyNoMoreInteractions(mockVerificationRepository);
        Mockito.verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("確認状態照会は未認証・手段照会・登録scope・別認証型をTX前に拒否する")
    void deniesVerificationLookupBeforeTransaction() {
        // Given
        VerificationId id = new VerificationId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        // When
        Throwable unauthenticated = Assertions.catchThrowable(() -> service.lookupVerification(id));
        authenticate("psp.method.read");
        Throwable methodRead = Assertions.catchThrowable(() -> service.lookupVerification(id));
        authenticate("psp.method.write");
        Throwable methodWrite = Assertions.catchThrowable(() -> service.lookupVerification(id));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.method.verify"))));
        Throwable wrongType = Assertions.catchThrowable(() -> service.lookupVerification(id));
        // Then
        Assertions.assertThat(unauthenticated).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(methodRead).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(methodWrite).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(wrongType).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(mockVerificationRepository, repository, transactionManager);
    }

    private static void authenticate(String scope) {
        PspTokenPolicy policy = new PspTokenPolicy(new PspSecurityProperties(true, ISSUER,
                ISSUER + "/protocol/openid-connect/certs", "fixture-sub", MERCHANT), Clock.fixed(NOW, ZoneOffset.UTC));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256")
                .issuer(ISSUER).subject("fixture-sub").audience(List.of("psp-api"))
                .claim("azp", "ec-psp").claim("typ", "Bearer").claim("scope", scope)
                .issuedAt(NOW.minusSeconds(1)).expiresAt(NOW.plusSeconds(299)).build();
        SecurityContextHolder.getContext().setAuthentication(policy.authenticate(token));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @EnableTransactionManagement
    static class TestConfiguration {
        @Bean
        PaymentCustomerRepository repository() {
            return Mockito.mock(PaymentCustomerRepository.class);
        }

        @Bean
        MockVerificationRepository mockVerificationRepository() {
            return Mockito.mock(MockVerificationRepository.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return Mockito.mock(PlatformTransactionManager.class);
        }

        @Bean
        PaymentCustomerApplicationService service(PaymentCustomerRepository repository,
                MockVerificationRepository mockVerificationRepository) {
            return new PaymentCustomerApplicationService(repository, mockVerificationRepository);
        }
    }
}
