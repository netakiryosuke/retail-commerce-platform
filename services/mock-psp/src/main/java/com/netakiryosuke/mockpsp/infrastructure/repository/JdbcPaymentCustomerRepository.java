package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import com.netakiryosuke.mockpsp.infrastructure.dao.PaymentCustomerReadDao;
import com.netakiryosuke.mockpsp.infrastructure.dto.PaymentCustomerReadRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcPaymentCustomerRepository implements PaymentCustomerRepository {
    private final JdbcClient jdbcClient;
    private final PaymentCustomerReadDao paymentCustomerReadDao;

    public JdbcPaymentCustomerRepository(JdbcClient jdbcClient, PaymentCustomerReadDao paymentCustomerReadDao) {
        this.jdbcClient = jdbcClient;
        this.paymentCustomerReadDao = paymentCustomerReadDao;
    }

    @Override
    public Optional<PaymentCustomer> findByMerchantIdAndId(String merchantId, PaymentCustomerId paymentCustomerId) {
        return restore(paymentCustomerReadDao.selectByMerchantIdAndId(merchantId, paymentCustomerId.value()));
    }

    @Override
    public Optional<PaymentCustomer> findByMerchantIdAndMerchantCustomerReference(String merchantId,
            MerchantCustomerReference merchantCustomerReference) {
        return restore(paymentCustomerReadDao.selectByMerchantIdAndMerchantCustomerReference(merchantId,
                merchantCustomerReference.value()));
    }

    private static Optional<PaymentCustomer> restore(List<PaymentCustomerReadRow> rows) {
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        PaymentCustomerReadRow first = rows.getFirst();
        if (rows.stream().anyMatch(row -> !Objects.equals(first.paymentCustomerId(), row.paymentCustomerId())
                || !Objects.equals(first.merchantId(), row.merchantId())
                || !Objects.equals(first.merchantCustomerReference(), row.merchantCustomerReference()))) {
            throw new IllegalStateException("Stored payment customer scope mismatch");
        }
        List<PaymentMethod> methods = rows.stream().filter(row -> row.paymentMethodId() != null)
                .map(row -> new PaymentMethod(new PaymentMethodId(row.paymentMethodId()),
                        new PaymentCustomerId(row.methodCustomerId()),
                        PspStoredValues.enumValue(MockInstrumentCode.class, row.mockInstrumentCode()),
                        PspStoredValues.enumValue(PaymentMethodState.class, row.state()),
                        row.brand(), row.lastFour(), row.createdAt().toInstant())).toList();
        return Optional.of(new PaymentCustomer(new PaymentCustomerId(first.paymentCustomerId()),
                first.merchantId(), new MerchantCustomerReference(first.merchantCustomerReference()), methods));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<PaymentCustomer> findForUpdateByMerchantIdAndId(String merchantId, PaymentCustomerId paymentCustomerId) {
        Optional<PaymentCustomerRow> parent = jdbcClient.sql("""
                SELECT
                    payment_customer_row.id,
                    payment_customer_row.merchant_id,
                    payment_customer_row.merchant_reference
                FROM mock_psp.payment_customers AS payment_customer_row
                WHERE payment_customer_row.id = :paymentCustomerId
                    AND payment_customer_row.merchant_id = :merchantId
                FOR UPDATE
                """)
                .param("paymentCustomerId", paymentCustomerId.value())
                .param("merchantId", merchantId)
                .query((resultSet, rowNumber) -> new PaymentCustomerRow(
                        new PaymentCustomerId(resultSet.getObject("id", UUID.class)),
                        resultSet.getString("merchant_id"),
                        new MerchantCustomerReference(resultSet.getObject("merchant_reference", UUID.class))))
                .optional();
        if (parent.isEmpty()) {
            return Optional.empty();
        }
        PaymentCustomerRow customerRow = parent.orElseThrow();
        List<PaymentMethod> paymentMethods = jdbcClient.sql("""
                SELECT
                    id,
                    customer_id,
                    mock_instrument_code,
                    state,
                    brand,
                    last_four,
                    created_at
                FROM mock_psp.payment_methods
                WHERE customer_id = :paymentCustomerId
                ORDER BY id
                FOR UPDATE
                """)
                .param("paymentCustomerId", customerRow.paymentCustomerId().value())
                .query(JdbcPaymentCustomerRepository::mapPaymentMethod)
                .list();
        return Optional.of(new PaymentCustomer(customerRow.paymentCustomerId(), customerRow.merchantId(),
                customerRow.merchantCustomerReference(), paymentMethods));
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
