package com.netakiryosuke.mockpsp.infrastructure.dao;

import com.netakiryosuke.mockpsp.infrastructure.dto.RefundRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class RefundDao {
    private final JdbcClient jdbcClient;

    public RefundDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<RefundRow> selectByMerchantIdAndId(String merchantId, UUID refundId) {
        return jdbcClient.sql("""
                SELECT
                    refund_row.id,
                    refund_row.capture_id,
                    refund_row.merchant_id,
                    refund_row.merchant_refund_reference,
                    refund_row.amount,
                    refund_row.currency,
                    refund_row.state,
                    refund_row.final_outcome,
                    refund_row.effective_at,
                    refund_row.failure_code
                FROM mock_psp.refunds AS refund_row
                INNER JOIN mock_psp.captures AS capture_row
                    ON capture_row.id = refund_row.capture_id
                    AND capture_row.state = 'SUCCEEDED'
                    AND refund_row.amount <= capture_row.amount
                    AND refund_row.effective_at >= capture_row.effective_at
                INNER JOIN mock_psp.authorizations AS authorization_row
                    ON authorization_row.id = capture_row.authorization_id
                    AND authorization_row.merchant_id = refund_row.merchant_id
                    AND authorization_row.state = 'CAPTURED'
                    AND authorization_row.amount = capture_row.amount
                INNER JOIN mock_psp.psp_operations AS capture_operation
                    ON capture_operation.merchant_id = refund_row.merchant_id
                    AND capture_operation.operation = 'CAPTURE'
                    AND capture_operation.result_ref = CAST(capture_row.id AS TEXT)
                    AND capture_operation.created_at >= authorization_row.effective_at
                    AND capture_operation.created_at < authorization_row.expires_at
                    AND capture_operation.created_at <= capture_row.effective_at
                INNER JOIN mock_psp.payment_methods AS payment_method_row
                    ON payment_method_row.id = authorization_row.method_id
                INNER JOIN mock_psp.payment_customers AS payment_customer_row
                    ON payment_customer_row.id = payment_method_row.customer_id
                    AND payment_customer_row.merchant_id = refund_row.merchant_id
                WHERE refund_row.merchant_id = :merchantId
                    AND refund_row.id = :refundId
                """)
                .param("merchantId", merchantId)
                .param("refundId", refundId)
                .query(RefundRow.class)
                .optional();
    }

    public Optional<RefundRow> selectByMerchantIdAndMerchantRefundReference(String merchantId,
            UUID merchantRefundReference) {
        return jdbcClient.sql("""
                SELECT
                    refund_row.id,
                    refund_row.capture_id,
                    refund_row.merchant_id,
                    refund_row.merchant_refund_reference,
                    refund_row.amount,
                    refund_row.currency,
                    refund_row.state,
                    refund_row.final_outcome,
                    refund_row.effective_at,
                    refund_row.failure_code
                FROM mock_psp.refunds AS refund_row
                INNER JOIN mock_psp.captures AS capture_row
                    ON capture_row.id = refund_row.capture_id
                    AND capture_row.state = 'SUCCEEDED'
                    AND refund_row.amount <= capture_row.amount
                    AND refund_row.effective_at >= capture_row.effective_at
                INNER JOIN mock_psp.authorizations AS authorization_row
                    ON authorization_row.id = capture_row.authorization_id
                    AND authorization_row.merchant_id = refund_row.merchant_id
                    AND authorization_row.state = 'CAPTURED'
                    AND authorization_row.amount = capture_row.amount
                INNER JOIN mock_psp.psp_operations AS capture_operation
                    ON capture_operation.merchant_id = refund_row.merchant_id
                    AND capture_operation.operation = 'CAPTURE'
                    AND capture_operation.result_ref = CAST(capture_row.id AS TEXT)
                    AND capture_operation.created_at >= authorization_row.effective_at
                    AND capture_operation.created_at < authorization_row.expires_at
                    AND capture_operation.created_at <= capture_row.effective_at
                INNER JOIN mock_psp.payment_methods AS payment_method_row
                    ON payment_method_row.id = authorization_row.method_id
                INNER JOIN mock_psp.payment_customers AS payment_customer_row
                    ON payment_customer_row.id = payment_method_row.customer_id
                    AND payment_customer_row.merchant_id = refund_row.merchant_id
                WHERE refund_row.merchant_id = :merchantId
                    AND refund_row.merchant_refund_reference = :merchantRefundReference
                """)
                .param("merchantId", merchantId)
                .param("merchantRefundReference", merchantRefundReference)
                .query(RefundRow.class)
                .optional();
    }

    public boolean lockCaptureForRefund(String merchantId, UUID captureId) {
        return jdbcClient.sql("""
                SELECT capture_row.id
                FROM mock_psp.captures AS capture_row
                INNER JOIN mock_psp.authorizations AS authorization_row
                    ON authorization_row.id = capture_row.authorization_id
                    AND authorization_row.merchant_id = :merchantId
                    AND authorization_row.state = 'CAPTURED'
                    AND authorization_row.amount = capture_row.amount
                INNER JOIN mock_psp.psp_operations AS capture_operation
                    ON capture_operation.merchant_id = authorization_row.merchant_id
                    AND capture_operation.operation = 'CAPTURE'
                    AND capture_operation.result_ref = CAST(capture_row.id AS TEXT)
                    AND capture_operation.created_at >= authorization_row.effective_at
                    AND capture_operation.created_at < authorization_row.expires_at
                    AND capture_operation.created_at <= capture_row.effective_at
                INNER JOIN mock_psp.payment_methods AS payment_method_row
                    ON payment_method_row.id = authorization_row.method_id
                INNER JOIN mock_psp.payment_customers AS payment_customer_row
                    ON payment_customer_row.id = payment_method_row.customer_id
                    AND payment_customer_row.merchant_id = authorization_row.merchant_id
                WHERE capture_row.id = :captureId
                    AND capture_row.state = 'SUCCEEDED'
                FOR UPDATE OF capture_row
                """)
                .param("merchantId", merchantId)
                .param("captureId", captureId)
                .query(UUID.class)
                .optional().isPresent();
    }

    public List<RefundRow> selectAllByCaptureId(UUID captureId) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    capture_id,
                    merchant_id,
                    merchant_refund_reference,
                    amount,
                    currency,
                    state,
                    final_outcome,
                    effective_at,
                    failure_code
                FROM mock_psp.refunds
                WHERE capture_id = :captureId
                """)
                .param("captureId", captureId)
                .query(RefundRow.class)
                .list();
    }

    public int insert(RefundRow row) {
        return jdbcClient.sql("""
                INSERT INTO mock_psp.refunds
                    (id, capture_id, merchant_id, merchant_refund_reference, amount, currency,
                    state, final_outcome, effective_at, failure_code)
                SELECT
                    :id,
                    capture_row.id,
                    :merchantId,
                    :reference,
                    :amount,
                    :currency,
                    :state,
                    :finalOutcome,
                    :effectiveAt,
                    :failureCode
                FROM mock_psp.captures AS capture_row
                WHERE capture_row.id = :captureId
                    AND capture_row.amount >= :amount
                    AND capture_row.effective_at <= :effectiveAt
                ON CONFLICT DO NOTHING
                """)
                .param("id", row.id())
                .param("captureId", row.captureId())
                .param("merchantId", row.merchantId())
                .param("reference", row.merchantRefundReference())
                .param("amount", row.amount())
                .param("currency", row.currency())
                .param("state", row.state())
                .param("finalOutcome", row.finalOutcome())
                .param("effectiveAt", row.effectiveAt())
                .param("failureCode", row.failureCode())
                .update();
    }
}
