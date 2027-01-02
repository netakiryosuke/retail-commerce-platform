package com.netakiryosuke.mockpsp.infrastructure.dao;

import com.netakiryosuke.mockpsp.infrastructure.dto.PaymentCustomerReadRow;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PaymentCustomerReadDao {
    private final JdbcClient jdbcClient;

    public PaymentCustomerReadDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<PaymentCustomerReadRow> selectByMerchantIdAndId(String merchantId, UUID paymentCustomerId) {
        return select(merchantId, paymentCustomerId, null);
    }

    public List<PaymentCustomerReadRow> selectByMerchantIdAndMerchantCustomerReference(String merchantId,
            UUID merchantCustomerReference) {
        return select(merchantId, null, merchantCustomerReference);
    }

    private List<PaymentCustomerReadRow> select(String merchantId, UUID paymentCustomerId, UUID merchantCustomerReference) {
        return jdbcClient.sql("""
                SELECT
                    customer_row.id AS payment_customer_id,
                    customer_row.merchant_id,
                    customer_row.merchant_reference AS merchant_customer_reference,
                    method_row.id AS payment_method_id,
                    method_row.customer_id AS method_customer_id,
                    method_row.mock_instrument_code,
                    method_row.state,
                    method_row.brand,
                    method_row.last_four,
                    method_row.created_at
                FROM mock_psp.payment_customers AS customer_row
                LEFT JOIN mock_psp.payment_methods AS method_row
                    ON method_row.customer_id = customer_row.id
                WHERE customer_row.merchant_id = :merchantId
                    AND (customer_row.id = CAST(:paymentCustomerId AS UUID)
                        OR customer_row.merchant_reference = CAST(:merchantCustomerReference AS UUID))
                ORDER BY method_row.id
                """)
                .param("merchantId", merchantId)
                .param("paymentCustomerId", paymentCustomerId)
                .param("merchantCustomerReference", merchantCustomerReference)
                .query(PaymentCustomerReadRow.class)
                .list();
    }
}
