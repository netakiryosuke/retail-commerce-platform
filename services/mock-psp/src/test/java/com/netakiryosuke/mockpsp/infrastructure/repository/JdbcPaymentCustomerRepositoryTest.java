package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import com.netakiryosuke.mockpsp.infrastructure.dao.PaymentCustomerReadDao;
import com.netakiryosuke.mockpsp.infrastructure.dto.PaymentCustomerReadRow;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcPaymentCustomerRepositoryTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec parentStatement = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcClient.StatementSpec methodStatement = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcPaymentCustomerRepository repository = new JdbcPaymentCustomerRepository(jdbcClient, new PaymentCustomerReadDao(jdbcClient));
    private final PaymentCustomerId customerId = new PaymentCustomerId(UUID.randomUUID());
    private final MerchantCustomerReference reference = new MerchantCustomerReference(UUID.randomUUID());

    @Test
    @DisplayName("顧客照会と参照検索は単一SQLの商店境界で複数手段を復元する")
    void readsCustomerByIdAndReference() {
        // Given
        PaymentMethodId firstId = new PaymentMethodId(UUID.randomUUID());
        PaymentMethodId secondId = new PaymentMethodId(UUID.randomUUID());
        PaymentMethod first = new PaymentMethod(firstId, customerId, MockInstrumentCode.MOCK_VISA,
                PaymentMethodState.ACTIVE, "MOCK VISA", "0001", Instant.EPOCH);
        PaymentMethod second = new PaymentMethod(secondId, customerId, MockInstrumentCode.MOCK_VISA,
                PaymentMethodState.INACTIVE, "MOCK VISA", "0001", Instant.EPOCH);
        JdbcClient.MappedQuerySpec<PaymentCustomerReadRow> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(parentStatement);
        Mockito.when(parentStatement.query(PaymentCustomerReadRow.class)).thenReturn(query);
        Mockito.when(query.list()).thenReturn(List.of(
                new PaymentCustomerReadRow(customerId.value(), "merchant", reference.value(), firstId.value(),
                        customerId.value(), "MOCK_VISA", "ACTIVE", first.brand(), first.lastFour(),
                        Instant.EPOCH.atOffset(ZoneOffset.UTC)),
                new PaymentCustomerReadRow(customerId.value(), "merchant", reference.value(), secondId.value(),
                        customerId.value(), "MOCK_VISA", "INACTIVE", second.brand(), second.lastFour(),
                        Instant.EPOCH.atOffset(ZoneOffset.UTC))));
        // When
        Optional<PaymentCustomer> byId = repository.findByMerchantIdAndId("merchant", customerId);
        Optional<PaymentCustomer> byReference = repository.findByMerchantIdAndMerchantCustomerReference("merchant", reference);
        // Then
        PaymentCustomer expected = new PaymentCustomer(customerId, "merchant", reference, List.of(first, second));
        Assertions.assertThat(byId).contains(expected);
        Assertions.assertThat(byReference).contains(expected);
        Mockito.verify(jdbcClient, Mockito.times(2)).sql(Mockito.contains("customer_row.merchant_id = :merchantId"));
        Mockito.verify(parentStatement, Mockito.times(2)).param("merchantId", "merchant");
        Mockito.verify(parentStatement).param("paymentCustomerId", customerId.value());
        Mockito.verify(parentStatement).param("paymentCustomerId", null);
        Mockito.verify(parentStatement).param("merchantCustomerReference", reference.value());
        Mockito.verify(parentStatement).param("merchantCustomerReference", null);
        Mockito.verifyNoMoreInteractions(jdbcClient);
    }

    @Test
    @DisplayName("手段を持たない顧客と顧客未観測を区別する")
    void distinguishesEmptyMethodsFromMissingCustomer() {
        // Given
        JdbcClient.MappedQuerySpec<PaymentCustomerReadRow> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(parentStatement);
        Mockito.when(parentStatement.query(PaymentCustomerReadRow.class)).thenReturn(query);
        Mockito.when(query.list()).thenReturn(List.of(new PaymentCustomerReadRow(customerId.value(), "merchant",
                reference.value(), null, null, null, null, null, null, null)), List.of());
        // When
        Optional<PaymentCustomer> emptyMethods = repository.findByMerchantIdAndId("merchant", customerId);
        Optional<PaymentCustomer> missing = repository.findByMerchantIdAndId("merchant", customerId);
        // Then
        Assertions.assertThat(emptyMethods).contains(new PaymentCustomer(customerId, "merchant", reference, List.of()));
        Assertions.assertThat(missing).isEmpty();
    }

    @Test
    @DisplayName("親のIDと商店を束縛し、取得できない場合は手段テーブルを検索しない")
    void returnsEmptyWithoutReadingMethods() {
        // Given
        JdbcClient.MappedQuerySpec<Object> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(parentStatement);
        Mockito.when(parentStatement.query(Mockito.<RowMapper<Object>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());
        // When
        Optional<PaymentCustomer> result = repository.findForUpdateByMerchantIdAndId("merchant", customerId);
        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(parentStatement).param("merchantId", "merchant");
        Mockito.verify(parentStatement).param("paymentCustomerId", customerId.value());
        Mockito.verify(jdbcClient).sql(Mockito.contains("FOR UPDATE"));
        Mockito.verifyNoInteractions(methodStatement);
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("mock_psp.payment_methods"));
    }

    @Test
    @DisplayName("顧客と無効手段の列を集約に復元し、手段の所属IDを束縛する")
    void mapsCustomerAndInactiveMethod() throws Exception {
        // Given
        ResultSet parent = Mockito.mock(ResultSet.class);
        Mockito.when(parent.getObject("id", UUID.class)).thenReturn(customerId.value());
        Mockito.when(parent.getString("merchant_id")).thenReturn("merchant");
        Mockito.when(parent.getObject("merchant_reference", UUID.class)).thenReturn(reference.value());
        PaymentMethod expected = new PaymentMethod(new PaymentMethodId(UUID.randomUUID()), customerId,
                MockInstrumentCode.MOCK_VISA, PaymentMethodState.INACTIVE, "MOCK VISA", "0001", Instant.EPOCH);
        ResultSet method = Mockito.mock(ResultSet.class);
        Mockito.when(method.getObject("id", UUID.class)).thenReturn(expected.id().value());
        Mockito.when(method.getObject("customer_id", UUID.class)).thenReturn(customerId.value());
        Mockito.when(method.getString("mock_instrument_code")).thenReturn("MOCK_VISA");
        Mockito.when(method.getString("state")).thenReturn("INACTIVE");
        Mockito.when(method.getString("brand")).thenReturn(expected.brand());
        Mockito.when(method.getString("last_four")).thenReturn(expected.lastFour());
        Mockito.when(method.getObject("created_at", OffsetDateTime.class)).thenReturn(Instant.EPOCH.atOffset(ZoneOffset.UTC));
        JdbcClient.MappedQuerySpec<Object> parentQuery = Mockito.mock();
        JdbcClient.MappedQuerySpec<PaymentMethod> methodQuery = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.contains("mock_psp.payment_customers"))).thenReturn(parentStatement);
        Mockito.when(jdbcClient.sql(Mockito.contains("mock_psp.payment_methods"))).thenReturn(methodStatement);
        Mockito.when(parentStatement.query(Mockito.<RowMapper<Object>>any())).thenAnswer(invocation -> {
            RowMapper<Object> mapper = invocation.getArgument(0);
            Object mapped = mapper.mapRow(parent, 0);
            Mockito.when(parentQuery.optional()).thenReturn(Optional.of(mapped));
            return parentQuery;
        });
        Mockito.when(methodStatement.query(Mockito.<RowMapper<PaymentMethod>>any())).thenAnswer(invocation -> {
            RowMapper<PaymentMethod> mapper = invocation.getArgument(0);
            PaymentMethod mapped = mapper.mapRow(method, 0);
            Mockito.when(methodQuery.list()).thenReturn(List.of(mapped));
            return methodQuery;
        });
        // When
        Optional<PaymentCustomer> result = repository.findForUpdateByMerchantIdAndId("merchant", customerId);
        // Then
        Assertions.assertThat(result).contains(new PaymentCustomer(customerId, "merchant", reference, List.of(expected)));
        Mockito.verify(methodStatement).param("paymentCustomerId", customerId.value());
    }

    @Test
    @DisplayName("新規顧客を一件だけ追記し書き込み件数不一致を拒否する")
    void insertsOnlyOnePaymentCustomer() {
        // Given
        PaymentCustomer customer = PaymentCustomer.register(
                new PaymentCustomerId(UUID.fromString("018f0000-0000-7000-8000-000000000007")), "merchant", reference);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO mock_psp.payment_customers"))).thenReturn(parentStatement);
        JdbcClient.MappedQuerySpec<Object> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.contains("FOR UPDATE"))).thenReturn(parentStatement);
        Mockito.when(parentStatement.query(Mockito.<RowMapper<Object>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());
        Mockito.when(parentStatement.update()).thenReturn(1, 0);

        // When
        PaymentCustomer inserted = repository.save(customer);

        // Then
        Assertions.assertThat(inserted).isEqualTo(customer);
        Mockito.verify(parentStatement, Mockito.times(2)).param("merchantId", "merchant");
        Mockito.verify(parentStatement).param("merchantReference", reference.value());
        Mockito.verify(parentStatement).param("id", customer.id().value());
        Assertions.assertThatThrownBy(() -> repository.save(customer)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("商店内顧客が存在しなければ手段を変更しない")
    void refusesMethodWritesOutsideMerchant() {
        // Given
        PaymentMethod method = PaymentMethod.register(
                new PaymentMethodId(UUID.fromString("018f0000-0000-7000-8000-000000000008")),
                customerId, MockInstrumentCode.MOCK_VISA, Instant.EPOCH);
        JdbcClient.MappedQuerySpec<Object> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(parentStatement);
        Mockito.when(parentStatement.query(Mockito.<RowMapper<Object>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());

        // When・Then
        PaymentMethod inactiveMethod = new PaymentMethod(method.id(), customerId, method.mockInstrumentCode(),
                PaymentMethodState.INACTIVE, method.brand(), method.lastFour(), method.createdAt());
        Assertions.assertThatThrownBy(() -> repository.save(
                new PaymentCustomer(customerId, "other", reference, List.of(method))))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> repository.save(
                new PaymentCustomer(customerId, "other", reference, List.of(inactiveMethod))))
                .isInstanceOf(IllegalArgumentException.class);
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("INSERT INTO mock_psp.payment_methods"));
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("UPDATE mock_psp.payment_methods"));
    }
}
