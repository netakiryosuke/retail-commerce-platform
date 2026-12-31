package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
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
    private final JdbcPaymentCustomerRepository repository = new JdbcPaymentCustomerRepository(jdbcClient);
    private final PaymentCustomerId customerId = new PaymentCustomerId(UUID.randomUUID());
    private final MerchantCustomerReference reference = new MerchantCustomerReference(UUID.randomUUID());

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
}
