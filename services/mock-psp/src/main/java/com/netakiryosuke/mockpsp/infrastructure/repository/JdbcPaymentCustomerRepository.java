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
    public Optional<PaymentCustomer> findActiveForUpdate(String merchantId, PaymentMethodId paymentMethodId) {
        PspJdbcTransaction.require(dataSource, jdbcClient);
        return jdbcClient.sql("""
                SELECT payment_method_row.id AS method_id, payment_method_row.customer_id,
                       payment_method_row.mock_instrument_code, payment_method_row.state,
                       payment_method_row.brand, payment_method_row.last_four, payment_method_row.created_at,
                       payment_customer_row.merchant_id, payment_customer_row.merchant_reference
                FROM mock_psp.payment_methods AS payment_method_row
                INNER JOIN mock_psp.payment_customers AS payment_customer_row ON payment_customer_row.id = payment_method_row.customer_id
                WHERE payment_method_row.id = :paymentMethodId AND payment_customer_row.merchant_id = :merchantId
                    AND payment_method_row.state = 'ACTIVE'
                FOR UPDATE OF payment_method_row
                """).params(Map.of("paymentMethodId", paymentMethodId.value(),
                        "merchantId", merchantId)).query(JdbcPaymentCustomerRepository::mapPaymentCustomer).list()
                .stream().findFirst();
    }

    private static PaymentCustomer mapPaymentCustomer(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            PaymentCustomerId paymentCustomerId = new PaymentCustomerId(resultSet.getObject("customer_id", UUID.class));
            PaymentMethod paymentMethod = new PaymentMethod(new PaymentMethodId(resultSet.getObject("method_id", UUID.class)),
                    paymentCustomerId, PspStoredValues.enumValue(MockInstrumentCode.class, resultSet.getString("mock_instrument_code")),
                    PspStoredValues.enumValue(PaymentMethodState.class, resultSet.getString("state")),
                    resultSet.getString("brand"), resultSet.getString("last_four"), instant(resultSet, "created_at"));
            return new PaymentCustomer(paymentCustomerId, resultSet.getString("merchant_id"),
                    new MerchantCustomerReference(resultSet.getObject("merchant_reference", UUID.class)), List.of(paymentMethod));
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Stored payment method is invalid", exception);
        }
    }

    private static Instant instant(ResultSet resultSet, String column) throws SQLException {
        OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

}
