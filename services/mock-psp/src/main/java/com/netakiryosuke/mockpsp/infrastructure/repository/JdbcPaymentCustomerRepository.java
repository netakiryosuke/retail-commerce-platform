package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPaymentCustomerRepository implements PaymentCustomerRepository {
    private final JdbcClient jdbcClient;
    private final DataSource dataSource;

    public JdbcPaymentCustomerRepository(DataSource dataSource) {
        this.dataSource = dataSource;
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    @Override
    public Optional<PaymentCustomer> findActiveForUpdateByMerchantIdAndPaymentMethodId(String merchantId, PaymentMethodId paymentMethodId) {
        PspJdbcTransaction.require(dataSource, jdbcClient);
        Optional<PaymentCustomerRow> parent = jdbcClient.sql("""
                SELECT payment_customer_row.id, payment_customer_row.merchant_id, payment_customer_row.merchant_reference
                FROM mock_psp.payment_customers AS payment_customer_row
                INNER JOIN mock_psp.payment_methods AS selected_method ON selected_method.customer_id = payment_customer_row.id
                WHERE selected_method.id = :paymentMethodId AND payment_customer_row.merchant_id = :merchantId
                FOR UPDATE OF payment_customer_row
                """).params(Map.of("paymentMethodId", paymentMethodId.value(), "merchantId", merchantId))
                .query(JdbcPaymentCustomerRepository::mapCustomerRow).optional();
        if (parent.isEmpty()) {
            return Optional.empty();
        }
        PaymentCustomerRow customerRow = parent.orElseThrow();
        List<PaymentMethod> paymentMethods = jdbcClient.sql("""
                SELECT id, customer_id, mock_instrument_code, state, brand, last_four, created_at
                FROM mock_psp.payment_methods
                WHERE customer_id = :paymentCustomerId
                ORDER BY id
                FOR UPDATE
                """).param("paymentCustomerId", customerRow.paymentCustomerId().value())
                .query(JdbcPaymentCustomerRepository::mapPaymentMethod).list();
        boolean selectedActive = paymentMethods.stream().anyMatch(paymentMethod ->
                paymentMethod.id().equals(paymentMethodId) && paymentMethod.state() == PaymentMethodState.ACTIVE);
        if (!selectedActive) {
            return Optional.empty();
        }
        return Optional.of(new PaymentCustomer(customerRow.paymentCustomerId(), customerRow.merchantId(),
                customerRow.merchantCustomerReference(), paymentMethods));
    }

    private static PaymentCustomerRow mapCustomerRow(ResultSet resultSet, int rowNumber) throws SQLException {
        return new PaymentCustomerRow(new PaymentCustomerId(resultSet.getObject("id", UUID.class)),
                resultSet.getString("merchant_id"),
                new MerchantCustomerReference(resultSet.getObject("merchant_reference", UUID.class)));
    }

    private static PaymentMethod mapPaymentMethod(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            return new PaymentMethod(new PaymentMethodId(resultSet.getObject("id", UUID.class)),
                    new PaymentCustomerId(resultSet.getObject("customer_id", UUID.class)),
                    PspStoredValues.enumValue(MockInstrumentCode.class, resultSet.getString("mock_instrument_code")),
                    PspStoredValues.enumValue(PaymentMethodState.class, resultSet.getString("state")),
                    resultSet.getString("brand"), resultSet.getString("last_four"), instant(resultSet, "created_at"));
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Stored payment method is invalid", exception);
        }
    }

    private record PaymentCustomerRow(PaymentCustomerId paymentCustomerId, String merchantId,
            MerchantCustomerReference merchantCustomerReference) {}

    private static Instant instant(ResultSet resultSet, String column) throws SQLException {
        OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

}
