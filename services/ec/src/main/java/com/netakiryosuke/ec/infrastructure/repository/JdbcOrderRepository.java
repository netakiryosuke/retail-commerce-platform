package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.Order;
import com.netakiryosuke.ec.domain.entity.OrderLine;
import com.netakiryosuke.ec.domain.repository.OrderRepository;
import com.netakiryosuke.ec.domain.valueobject.OrderStatus;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcOrderRepository implements OrderRepository {
    private final JdbcClient jdbcClient;

    public JdbcOrderRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<Order> findById(UUID orderId) {
        return jdbcClient.sql("""
                SELECT
                    ec_orders.id,
                    ec_orders.order_number,
                    ec_orders.checkout_id,
                    ec_orders.attempt_id,
                    ec_orders.member_id,
                    ec_orders.state,
                    ec_orders.last_trade_completed_at,
                    ec_orders.agreed_gross_yen,
                    ec_orders.agreed_charge_yen,
                    ec_orders.agreed_discount_yen,
                    ec_orders.agreed_shipping_yen,
                    ec_orders.point_total,
                    ec_orders.earned_rule_version,
                    ec_orders.psp_authorization_id,
                    ec_orders.inventory_reservation_id,
                    ec_orders.point_reservation_id,
                    ec_orders.accepted_at,
                    ec_orders.version,
                    order_lines.order_id,
                    order_lines.line_id,
                    order_lines.source_checkout_line_id,
                    order_lines.sku_id,
                    order_lines.common_category_id,
                    order_lines.category_name,
                    order_lines.sku_name,
                    order_lines.quantity,
                    order_lines.price_yen,
                    order_lines.price_type,
                    order_lines.adopted_price_version_id,
                    order_lines.quote_tax_rate_bps,
                    order_lines.point_earn_allowed,
                    order_lines.point_redeem_allowed,
                    order_lines.point_rule_version,
                    order_lines.gross_amount,
                    order_lines.used_points,
                    order_lines.allocated_discount,
                    order_lines.charge_amount
                FROM ec.ec_orders
                LEFT JOIN ec.order_lines ON ec_orders.id = order_lines.order_id
                WHERE ec_orders.id = :orderId
                ORDER BY order_lines.line_id
                """)
                .param("orderId", orderId)
                .query(JdbcOrderRepository::mapOrder);
    }

    @Override
    public Optional<Order> findByIdForUpdate(UUID orderId) {
        requireWriteTransaction();
        return jdbcClient.sql("""
                SELECT id FROM ec.ec_orders WHERE id = :orderId FOR UPDATE
                """)
                .param("orderId", orderId)
                .query(UUID.class)
                .optional()
                .flatMap(this::findById);
    }

    @Override
    public Order save(Order order) {
        requireWriteTransaction();
        if (order.version() == 0) {
            if (order.state() != OrderStatus.ACCEPTED) {
                throw new IllegalStateException("New order must be accepted");
            }
            int inserted = jdbcClient.sql("""
                INSERT INTO ec.ec_orders (
                    id,
                    order_number,
                    checkout_id,
                    attempt_id,
                    member_id,
                    state,
                    last_trade_completed_at,
                    agreed_gross_yen,
                    agreed_charge_yen,
                    agreed_discount_yen,
                    agreed_shipping_yen,
                    point_total,
                    earned_rule_version,
                    psp_authorization_id,
                    inventory_reservation_id,
                    point_reservation_id,
                    accepted_at,
                    version
                ) VALUES (
                    :id,
                    :orderNumber,
                    :checkoutId,
                    :attemptId,
                    :memberId,
                    :state,
                    :lastTradeCompletedAt,
                    :agreedGrossYen,
                    :agreedChargeYen,
                    :agreedDiscountYen,
                    :agreedShippingYen,
                    :pointTotal,
                    :earnedRuleVersion,
                    :pspAuthorizationId,
                    :inventoryReservationId,
                    :pointReservationId,
                    :acceptedAt,
                    :version
                )
                """)
                .param("id", order.id())
                .param("orderNumber", order.orderNumber())
                .param("checkoutId", order.checkoutId())
                .param("attemptId", order.attemptId())
                .param("memberId", order.memberId())
                .param("state", order.state().name())
                .param("lastTradeCompletedAt", order.lastTradeCompletedAt() == null ? null
                        : order.lastTradeCompletedAt().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("agreedGrossYen", order.agreedGrossYen())
                .param("agreedChargeYen", order.agreedChargeYen())
                .param("agreedDiscountYen", order.agreedDiscountYen())
                .param("agreedShippingYen", order.agreedShippingYen())
                .param("pointTotal", order.pointTotal())
                .param("earnedRuleVersion", order.earnedRuleVersion())
                .param("pspAuthorizationId", order.pspAuthorizationId(), Types.OTHER)
                .param("inventoryReservationId", order.inventoryReservationId())
                .param("pointReservationId", order.pointReservationId(), Types.OTHER)
                .param("acceptedAt", order.acceptedAt().atOffset(ZoneOffset.UTC))
                .param("version", order.version())
                .update();
            if (inserted != 1) {
                throw new IllegalStateException("Order insert failed");
            }
            for (OrderLine line : order.lines()) {
                insertLine(line);
            }
            return findById(order.id()).orElseThrow();
        }

        Order current = findByIdForUpdate(order.id())
                .orElseThrow(() -> new OptimisticLockingFailureException("Order does not exist"));
        if (current.version() != order.version() - 1) {
            throw new OptimisticLockingFailureException("Order version conflict");
        }
        Order expected = switch (order.state()) {
            case ACCEPTED -> throw new IllegalStateException("Order cannot become accepted again");
            case PREPARING -> current.prepareShipment(current.version());
            case CANCEL_PENDING -> current.beginCancellation(current.version());
            case CANCELLED -> current.completeCancellation(current.version(), order.lastTradeCompletedAt());
            case SHIPPING_PENDING -> current.beginShipment(current.version());
            case PAYMENT_ATTENTION -> current.markPaymentAttention(current.version());
            case SHIPPED -> current.confirmShipment(current.version());
            case DELIVERED -> current.completeDelivery(current.version(), order.lastTradeCompletedAt());
        };
        Order ordered = new Order(order.id(), order.orderNumber(), order.checkoutId(), order.attemptId(),
                order.memberId(), order.state(), order.lastTradeCompletedAt(), order.agreedGrossYen(),
                order.agreedChargeYen(), order.agreedDiscountYen(), order.agreedShippingYen(), order.pointTotal(),
                order.earnedRuleVersion(), order.pspAuthorizationId(), order.inventoryReservationId(),
                order.pointReservationId(), order.acceptedAt(), order.version(), expected.lines());
        if (!expected.equals(ordered) || !new HashSet<>(expected.lines()).equals(new HashSet<>(order.lines()))) {
            throw new IllegalStateException("Order snapshot cannot change");
        }

        int updated = jdbcClient.sql("""
                UPDATE ec.ec_orders
                SET state = :state,
                    last_trade_completed_at = :completedAt,
                    version = :version
                WHERE id = :orderId
                  AND version = :expectedVersion
                """)
                .param("state", order.state().name())
                .param("completedAt", order.lastTradeCompletedAt() == null ? null
                        : order.lastTradeCompletedAt().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("version", order.version())
                .param("orderId", order.id())
                .param("expectedVersion", current.version())
                .update();
        if (updated != 1) {
            throw new OptimisticLockingFailureException("Order version conflict");
        }
        return findById(order.id()).orElseThrow();
    }

    private void insertLine(OrderLine line) {
        int inserted = jdbcClient.sql("""
                INSERT INTO ec.order_lines (
                    order_id,
                    line_id,
                    source_checkout_line_id,
                    sku_id,
                    common_category_id,
                    category_name,
                    sku_name,
                    quantity,
                    price_yen,
                    price_type,
                    adopted_price_version_id,
                    quote_tax_rate_bps,
                    point_earn_allowed,
                    point_redeem_allowed,
                    point_rule_version,
                    gross_amount,
                    used_points,
                    allocated_discount,
                    charge_amount
                ) VALUES (
                    :orderId,
                    :lineId,
                    :sourceCheckoutLineId,
                    :skuId,
                    :commonCategoryId,
                    :categoryName,
                    :skuName,
                    :quantity,
                    :priceYen,
                    :priceType,
                    :adoptedPriceVersionId,
                    :quoteTaxRateBps,
                    :pointEarnAllowed,
                    :pointRedeemAllowed,
                    :pointRuleVersion,
                    :grossAmount,
                    :usedPoints,
                    :allocatedDiscount,
                    :chargeAmount
                )
                """)
                .param("orderId", line.orderId())
                .param("lineId", line.lineId())
                .param("sourceCheckoutLineId", line.sourceCheckoutLineId())
                .param("skuId", line.skuId())
                .param("commonCategoryId", line.commonCategoryId())
                .param("categoryName", line.categoryName())
                .param("skuName", line.skuName())
                .param("quantity", line.quantity())
                .param("priceYen", line.priceYen())
                .param("priceType", line.priceType().name())
                .param("adoptedPriceVersionId", line.adoptedPriceVersionId())
                .param("quoteTaxRateBps", line.quoteTaxRateBps())
                .param("pointEarnAllowed", line.pointEarnAllowed())
                .param("pointRedeemAllowed", line.pointRedeemAllowed())
                .param("pointRuleVersion", line.pointRuleVersion())
                .param("grossAmount", line.grossAmount())
                .param("usedPoints", line.usedPoints())
                .param("allocatedDiscount", line.allocatedDiscount())
                .param("chargeAmount", line.chargeAmount())
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("Order line insert failed");
        }
    }

    private static Optional<Order> mapOrder(ResultSet rows) throws SQLException {
        if (!rows.next()) {
            return Optional.empty();
        }
        OffsetDateTime completedAt = rows.getObject("last_trade_completed_at", OffsetDateTime.class);
        List<OrderLine> lines = new ArrayList<>();
        UUID orderId = rows.getObject("id", UUID.class);
        String orderNumber = rows.getString("order_number");
        UUID checkoutId = rows.getObject("checkout_id", UUID.class);
        UUID attemptId = rows.getObject("attempt_id", UUID.class);
        UUID memberId = rows.getObject("member_id", UUID.class);
        OrderStatus state = OrderStatus.valueOf(rows.getString("state"));
        long agreedGrossYen = rows.getLong("agreed_gross_yen");
        long agreedChargeYen = rows.getLong("agreed_charge_yen");
        long agreedDiscountYen = rows.getLong("agreed_discount_yen");
        long agreedShippingYen = rows.getLong("agreed_shipping_yen");
        long pointTotal = rows.getLong("point_total");
        String earnedRuleVersion = rows.getString("earned_rule_version");
        UUID pspAuthorizationId = rows.getObject("psp_authorization_id", UUID.class);
        UUID inventoryReservationId = rows.getObject("inventory_reservation_id", UUID.class);
        UUID pointReservationId = rows.getObject("point_reservation_id", UUID.class);
        OffsetDateTime acceptedAt = rows.getObject("accepted_at", OffsetDateTime.class);
        long version = rows.getLong("version");
        do {
            if (rows.getObject("line_id", UUID.class) != null) {
                lines.add(new OrderLine(
                        rows.getObject("order_id", UUID.class),
                        rows.getObject("line_id", UUID.class),
                        rows.getObject("source_checkout_line_id", UUID.class),
                        rows.getObject("sku_id", UUID.class),
                        rows.getObject("common_category_id", UUID.class),
                        rows.getString("category_name"),
                        rows.getString("sku_name"),
                        rows.getLong("quantity"),
                        rows.getLong("price_yen"),
                        PriceType.valueOf(rows.getString("price_type")),
                        rows.getObject("adopted_price_version_id", UUID.class),
                        rows.getInt("quote_tax_rate_bps"),
                        rows.getBoolean("point_earn_allowed"),
                        rows.getBoolean("point_redeem_allowed"),
                        rows.getString("point_rule_version"),
                        rows.getLong("gross_amount"),
                        rows.getLong("used_points"),
                        rows.getLong("allocated_discount"),
                        rows.getLong("charge_amount")));
            }
        } while (rows.next());
        return Optional.of(new Order(orderId, orderNumber, checkoutId, attemptId, memberId, state,
                completedAt == null ? null : completedAt.toInstant(), agreedGrossYen, agreedChargeYen,
                agreedDiscountYen, agreedShippingYen, pointTotal, earnedRuleVersion, pspAuthorizationId,
                inventoryReservationId, pointReservationId, acceptedAt.toInstant(), version, lines));
    }

    private static void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Order write or lock requires a write transaction");
        }
    }
}
