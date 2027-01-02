package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import com.netakiryosuke.mockpsp.infrastructure.dao.PaymentCustomerReadDao;
import com.netakiryosuke.mockpsp.test.support.GuardedPspFixtureDataSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

@EnabledIfEnvironmentVariable(named = "MOCK_PSP_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcPaymentCustomerWriteIntegrationTest {
    private static final String MERCHANT = "customer-write-fixture";
    private static final String OTHER_MERCHANT = "customer-write-other";
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private JdbcPaymentCustomerRepository repository;
    private DataSourceTransactionManager transactionManager;
    private TransactionStatus transaction;

    @BeforeEach
    void setUp() {
        Assertions.assertThat(System.getenv("MOCK_PSP_JDBC_TEST_ISOLATED")).isEqualTo("true");
        GuardedPspFixtureDataSource dataSource = GuardedPspFixtureDataSource.create(
                System.getenv("MOCK_PSP_JDBC_TEST_URL"),
                System.getenv("MOCK_PSP_JDBC_TEST_USER"),
                System.getenv("MOCK_PSP_JDBC_TEST_PASSWORD"),
                System.getenv("MOCK_PSP_JDBC_TEST_MARKER"));
        JdbcClient jdbcClient = JdbcClient.create(dataSource);
        repository = new JdbcPaymentCustomerRepository(jdbcClient, new PaymentCustomerReadDao(jdbcClient));
        transactionManager = new DataSourceTransactionManager(dataSource);
        DefaultTransactionDefinition definition = new DefaultTransactionDefinition();
        definition.setTimeout(20);
        transaction = transactionManager.getTransaction(definition);
    }

    @AfterEach
    void rollbackFixture() {
        if (transaction != null) {
            transactionManager.rollback(transaction);
        }
    }

    @Test
    @DisplayName("顧客と模擬手段を商店内に登録し既存属性を保持して論理無効化する")
    void persistsCustomerAndMethodAndDeactivation() {
        // Given
        PaymentCustomer customer = customer(MERCHANT, new MerchantCustomerReference(UUID.randomUUID()));
        PaymentCustomer withMethod = customer.registerPaymentMethod(new PaymentMethodId(newId()),
                MockInstrumentCode.MOCK_VISA, NOW);
        PaymentMethod method = withMethod.paymentMethods().getFirst();
        PaymentCustomer inactiveCustomer = withMethod.deactivatePaymentMethod(method.id());
        PaymentMethod inactiveMethod = inactiveCustomer.lookupPaymentMethod(method.id());

        // When
        repository.save(customer);
        repository.save(withMethod);
        Assertions.assertThat(repository.findByMerchantIdAndId(MERCHANT, customer.id())).contains(withMethod);
        repository.save(inactiveCustomer);
        repository.save(inactiveCustomer);

        // Then
        Assertions.assertThat(inactiveMethod.state()).isEqualTo(PaymentMethodState.INACTIVE);
        Assertions.assertThatThrownBy(() -> repository.save(withMethod))
                .isInstanceOf(IllegalArgumentException.class);
        PaymentMethod alteredMethod = new PaymentMethod(method.id(), customer.id(), method.mockInstrumentCode(),
                PaymentMethodState.INACTIVE, method.brand(), method.lastFour(), NOW.plusSeconds(1));
        PaymentCustomer alteredCustomer = new PaymentCustomer(customer.id(), MERCHANT,
                customer.merchantCustomerReference(), List.of(alteredMethod));
        Assertions.assertThatThrownBy(() -> repository.save(alteredCustomer))
                .isInstanceOf(IllegalArgumentException.class);
        PaymentCustomer imprecise = inactiveCustomer.registerPaymentMethod(new PaymentMethodId(newId()),
                MockInstrumentCode.MOCK_MASTERCARD, NOW.plusNanos(1));
        Assertions.assertThatThrownBy(() -> repository.save(imprecise))
                .isInstanceOf(IllegalArgumentException.class);
        PaymentMethod legacyIdMethod = new PaymentMethod(new PaymentMethodId(UUID.randomUUID()), customer.id(),
                MockInstrumentCode.MOCK_VISA, PaymentMethodState.ACTIVE, "MOCK VISA", "0001", NOW);
        PaymentCustomer wrongVersion = new PaymentCustomer(customer.id(), MERCHANT,
                customer.merchantCustomerReference(), List.of(inactiveMethod, legacyIdMethod));
        Assertions.assertThatThrownBy(() -> repository.save(wrongVersion))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(repository.findByMerchantIdAndId(MERCHANT, customer.id())).contains(inactiveCustomer);
        Assertions.assertThat(repository.findByMerchantIdAndMerchantCustomerReference(MERCHANT,
                customer.merchantCustomerReference())).contains(inactiveCustomer);
        Assertions.assertThat(repository.findByMerchantIdAndId(OTHER_MERCHANT, customer.id())).isEmpty();
    }

    @Test
    @DisplayName("別商店との同一参照は独立し他商店の手段登録・無効化を拒否する")
    void isolatesMerchants() {
        // Given
        MerchantCustomerReference reference = new MerchantCustomerReference(UUID.randomUUID());
        PaymentCustomer customer = repository.save(customer(MERCHANT, reference));
        PaymentCustomer otherCustomer = repository.save(customer(OTHER_MERCHANT, reference));
        PaymentCustomer withMethod = customer.registerPaymentMethod(new PaymentMethodId(newId()),
                MockInstrumentCode.MOCK_DECLINE, NOW);
        PaymentMethod method = withMethod.paymentMethods().getFirst();
        PaymentCustomer otherWithMethod = new PaymentCustomer(customer.id(), OTHER_MERCHANT, reference, withMethod.paymentMethods());
        PaymentCustomer inactiveCustomer = withMethod.deactivatePaymentMethod(method.id());
        PaymentCustomer otherInactive = new PaymentCustomer(customer.id(), OTHER_MERCHANT, reference, inactiveCustomer.paymentMethods());

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(otherWithMethod))
                .isInstanceOf(IllegalArgumentException.class);
        repository.save(withMethod);
        Assertions.assertThatThrownBy(() -> repository.save(otherInactive))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(repository.findByMerchantIdAndMerchantCustomerReference(MERCHANT, reference))
                .contains(withMethod);
        Assertions.assertThat(repository.findByMerchantIdAndMerchantCustomerReference(OTHER_MERCHANT, reference))
                .contains(otherCustomer);
    }

    private static PaymentCustomer customer(String merchantId, MerchantCustomerReference reference) {
        return PaymentCustomer.register(new PaymentCustomerId(newId()), merchantId, reference);
    }

    private static UUID newId() {
        UUID random = UUID.randomUUID();
        return new UUID((random.getMostSignificantBits() & 0xffffffffffff0fffL) | 0x7000L,
                random.getLeastSignificantBits());
    }
}
