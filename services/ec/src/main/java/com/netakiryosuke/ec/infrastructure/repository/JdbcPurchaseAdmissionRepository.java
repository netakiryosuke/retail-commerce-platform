package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.PurchaseAdmission;
import com.netakiryosuke.ec.domain.repository.PurchaseAdmissionRepository;
import com.netakiryosuke.ec.domain.valueobject.PurchaseAdmissionState;
import java.sql.Types;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcPurchaseAdmissionRepository implements PurchaseAdmissionRepository {
    private final JdbcClient jdbcClient;

    public JdbcPurchaseAdmissionRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<PurchaseAdmission> findByCheckoutIdForUpdate(UUID checkoutId) {
        requireTransaction();
        return jdbcClient.sql("""
                SELECT admission_id, member_id, checkout_id, order_id, state, operation_key, version
                FROM ec.purchase_admissions WHERE checkout_id = :checkoutId FOR UPDATE
                """)
                .param("checkoutId", checkoutId)
                .query((row, rowNumber) -> new PurchaseAdmission(row.getObject("admission_id", UUID.class),
                        row.getObject("member_id", UUID.class), row.getObject("checkout_id", UUID.class),
                        row.getObject("order_id", UUID.class), PurchaseAdmissionState.valueOf(row.getString("state")),
                        row.getString("operation_key"), row.getLong("version")))
                .optional();
    }

    @Override
    public PurchaseAdmission save(PurchaseAdmission admission) {
        requireTransaction();
        if (admission.version() == 0) {
            if (admission.state() != PurchaseAdmissionState.ACTIVE) {
                throw new IllegalStateException("New purchase admission must be active");
            }
            int inserted = jdbcClient.sql("""
                    INSERT INTO ec.purchase_admissions
                        (admission_id, member_id, checkout_id, order_id, state, operation_key, version)
                    VALUES (:id, :memberId, :checkoutId, :orderId, :state, :operationKey, :version)
                    """)
                    .param("id", admission.id())
                    .param("memberId", admission.memberId())
                    .param("checkoutId", admission.checkoutId())
                    .param("orderId", admission.orderId(), Types.OTHER)
                    .param("state", admission.state().name())
                    .param("operationKey", admission.operationKey())
                    .param("version", admission.version())
                    .update();
            if (inserted != 1) {
                throw new IllegalStateException("Purchase admission insert count conflicts");
            }
            return admission;
        }
        int updated = jdbcClient.sql("""
                UPDATE ec.purchase_admissions SET state = :state, order_id = :orderId, version = :version
                WHERE admission_id = :id AND member_id = :memberId AND checkout_id = :checkoutId
                    AND operation_key = :operationKey AND version = :previousVersion
                    AND ((state = 'ACTIVE' AND :state IN ('COMPENSATING', 'CLOSED', 'ORDER_ACTIVE'))
                        OR (state = 'COMPENSATING' AND :state = 'CLOSED'))
                """)
                .param("state", admission.state().name())
                .param("orderId", admission.orderId(), Types.OTHER)
                .param("version", admission.version())
                .param("id", admission.id())
                .param("memberId", admission.memberId())
                .param("checkoutId", admission.checkoutId())
                .param("operationKey", admission.operationKey())
                .param("previousVersion", admission.version() - 1)
                .update();
        if (updated != 1) {
            throw new OptimisticLockingFailureException("Purchase admission version conflicts");
        }
        return admission;
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Purchase admission requires a write transaction");
        }
    }
}
