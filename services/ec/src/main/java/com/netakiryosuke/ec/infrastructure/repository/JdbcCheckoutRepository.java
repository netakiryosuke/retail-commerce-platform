package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.Checkout;
import com.netakiryosuke.ec.domain.entity.CheckoutLine;
import com.netakiryosuke.ec.domain.repository.CheckoutRepository;
import com.netakiryosuke.ec.domain.valueobject.CheckoutAmounts;
import com.netakiryosuke.ec.domain.valueobject.CheckoutSelection;
import com.netakiryosuke.ec.domain.valueobject.CheckoutState;
import com.netakiryosuke.ec.domain.valueobject.DeliveryDestination;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class JdbcCheckoutRepository implements CheckoutRepository {
    private final JdbcClient jdbcClient;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public JdbcCheckoutRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<Checkout> findById(UUID checkoutId) {
        return jdbcClient.sql("""
                SELECT
                    checkouts.id AS parent_id,
                    checkouts.cart_id AS parent_cart_id,
                    checkouts.member_id AS parent_member_id,
                    checkouts.cart_version AS parent_cart_version,
                    checkouts.state AS parent_state,
                    checkouts.inventory_reservation_id AS parent_inventory_reservation_id,
                    checkouts.expires_at AS parent_expires_at,
                    checkouts.delivery_snapshot IS NOT NULL AS has_delivery_snapshot,
                    jsonb_typeof(checkouts.delivery_snapshot->'recipientName') = 'string'
                        AND jsonb_typeof(checkouts.delivery_snapshot->'postalCode') = 'string'
                        AND jsonb_typeof(checkouts.delivery_snapshot->'prefecture') = 'string'
                        AND jsonb_typeof(checkouts.delivery_snapshot->'city') = 'string'
                        AND jsonb_typeof(checkouts.delivery_snapshot->'addressLine1') = 'string'
                        AND jsonb_typeof(checkouts.delivery_snapshot->'phone') = 'string'
                        AND jsonb_typeof(checkouts.delivery_snapshot->'addressLine2') IN ('string', 'null')
                        AS valid_delivery_snapshot,
                    checkouts.delivery_snapshot->>'recipientName' AS delivery_recipient_name,
                    checkouts.delivery_snapshot->>'postalCode' AS delivery_postal_code,
                    checkouts.delivery_snapshot->>'prefecture' AS delivery_prefecture,
                    checkouts.delivery_snapshot->>'city' AS delivery_city,
                    checkouts.delivery_snapshot->>'addressLine1' AS delivery_address_line1,
                    checkouts.delivery_snapshot->>'addressLine2' AS delivery_address_line2,
                    checkouts.delivery_snapshot->>'phone' AS delivery_phone,
                    checkouts.requested_points AS parent_requested_points,
                    checkouts.quote_id AS parent_quote_id,
                    checkouts.quote_version AS parent_quote_version,
                    checkouts.gross_yen AS parent_gross_yen,
                    checkouts.tax_yen AS parent_tax_yen,
                    checkouts.net_yen AS parent_net_yen,
                    checkouts.discount_yen AS parent_discount_yen,
                    checkouts.shipping_yen AS parent_shipping_yen,
                    checkouts.charge_yen AS parent_charge_yen,
                    checkouts.created_at AS parent_created_at,
                    checkouts.version AS parent_version,
                    checkout_lines.checkout_id AS line_checkout_id,
                    checkout_lines.line_id AS line_line_id,
                    checkout_lines.cart_id AS line_cart_id,
                    checkout_lines.sku_id AS line_sku_id,
                    checkout_lines.quantity AS line_quantity,
                    checkout_lines.cart_line_version AS line_cart_line_version,
                    checkout_lines.common_category_id AS line_common_category_id,
                    checkout_lines.category_name AS line_category_name,
                    checkout_lines.sku_name AS line_sku_name,
                    checkout_lines.product_version AS line_product_version,
                    checkout_lines.price_version_id AS line_price_version_id,
                    checkout_lines.tax_version_id AS line_tax_version_id,
                    checkout_lines.point_rule_version AS line_point_rule_version,
                    checkout_lines.unit_price_yen AS line_unit_price_yen,
                    checkout_lines.price_type AS line_price_type,
                    checkout_lines.quote_tax_rate_bps AS line_quote_tax_rate_bps,
                    checkout_lines.common_point_earn_allowed AS line_common_point_earn_allowed,
                    checkout_lines.common_point_redeem_allowed AS line_common_point_redeem_allowed,
                    checkout_lines.ec_point_earn_allowed AS line_ec_point_earn_allowed,
                    checkout_lines.ec_point_redeem_allowed AS line_ec_point_redeem_allowed,
                    checkout_lines.gross_yen AS line_gross_yen,
                    checkout_lines.discount_yen AS line_discount_yen,
                    checkout_lines.charge_yen AS line_charge_yen,
                    checkout_lines.tax_yen AS line_tax_yen,
                    checkout_lines.net_yen AS line_net_yen,
                    checkout_lines.earned_points AS line_earned_points,
                    ec_orders.id AS accepted_order_id
                FROM ec.checkouts
                LEFT JOIN ec.checkout_lines ON checkouts.id = checkout_lines.checkout_id
                LEFT JOIN ec.ec_orders ON checkouts.id = ec_orders.checkout_id
                WHERE checkouts.id = :checkoutId
                ORDER BY checkout_lines.line_id
                """)
                .param("checkoutId", checkoutId)
                .query(this::mapCheckout);
    }

    @Override
    public Optional<Checkout> findByIdForUpdate(UUID checkoutId) {
        requireWriteTransaction();
        return jdbcClient.sql("""
                SELECT id FROM ec.checkouts WHERE id = :checkoutId FOR UPDATE
                """)
                .param("checkoutId", checkoutId)
                .query(UUID.class)
                .optional()
                .flatMap(this::findById);
    }

    @Override
    public Checkout save(Checkout checkout) {
        requireWriteTransaction();
        if (checkout.version() == 0) {
            if (checkout.state() != CheckoutState.REQUESTING) {
                throw new IllegalStateException("New checkout must be requesting");
            }
            int inserted = bindParent(jdbcClient.sql("""
                    INSERT INTO ec.checkouts (
                    id,
                    cart_id,
                    member_id,
                    cart_version,
                    state,
                    inventory_reservation_id,
                    expires_at,
                    delivery_snapshot,
                    requested_points,
                    quote_id,
                    quote_version,
                    gross_yen,
                    tax_yen,
                    net_yen,
                    discount_yen,
                    shipping_yen,
                    charge_yen,
                    created_at,
                    version
                    ) VALUES (
                    :id,
                    :cart_id,
                    :member_id,
                    :cart_version,
                    :state,
                    :inventory_reservation_id,
                    :expires_at,
                    CAST(:delivery_snapshot AS jsonb),
                    :requested_points,
                    :quote_id,
                    :quote_version,
                    :gross_yen,
                    :tax_yen,
                    :net_yen,
                    :discount_yen,
                    :shipping_yen,
                    :charge_yen,
                    :created_at,
                    :version
                    )
                    """), checkout).update();
            requireOne(inserted);
            insertLines(checkout);
            return checkout;
        }
        Checkout previous = findByIdForUpdate(checkout.id())
                .orElseThrow(() -> new OptimisticLockingFailureException("Checkout version conflicts"));
        if (previous.version() != checkout.version() - 1) {
            throw new OptimisticLockingFailureException("Checkout version conflicts");
        }
        validateUpdate(previous, checkout);
        if (checkout.state() == CheckoutState.COMPLETED) {
            UUID accepted = jdbcClient.sql("SELECT id FROM ec.ec_orders WHERE checkout_id = :id")
                    .param("id", checkout.id()).query(UUID.class).optional().orElse(null);
            if (!Objects.equals(accepted, checkout.orderId())) {
                throw new IllegalStateException("Checkout order does not match");
            }
        }
        int updated = bindParent(jdbcClient.sql("""
                    UPDATE ec.checkouts SET
                    state = :state,
                    inventory_reservation_id = :inventory_reservation_id,
                    expires_at = :expires_at,
                    delivery_snapshot = CAST(:delivery_snapshot AS jsonb),
                    requested_points = :requested_points,
                    quote_id = :quote_id,
                    quote_version = :quote_version,
                    gross_yen = :gross_yen,
                    tax_yen = :tax_yen,
                    net_yen = :net_yen,
                    discount_yen = :discount_yen,
                    shipping_yen = :shipping_yen,
                    charge_yen = :charge_yen,
                    version = :version
                    WHERE id = :id AND version = :previousVersion
                    """), checkout).param("previousVersion", previous.version()).update();
        if (updated != 1) {
            throw new OptimisticLockingFailureException("Checkout version conflicts");
        }
        if (!new HashSet<>(previous.lines()).equals(new HashSet<>(checkout.lines()))) {
            int deleted = jdbcClient.sql("DELETE FROM ec.checkout_lines WHERE checkout_id = :id")
                    .param("id", checkout.id()).update();
            if (deleted != previous.selections().size()) {
                throw new IllegalStateException("Checkout line count conflicts");
            }
            insertLines(checkout);
        }
        return checkout;
    }

    private static void validateUpdate(Checkout previous, Checkout next) {
        if (!previous.cartId().equals(next.cartId()) || !previous.memberId().equals(next.memberId())
                || previous.cartVersion() != next.cartVersion() || !previous.createdAt().equals(next.createdAt())
                || !new HashSet<>(previous.selections()).equals(new HashSet<>(next.selections()))
                || previous.state().isTerminal()
                || (previous.inventoryReservationId() != null
                    && !previous.inventoryReservationId().equals(next.inventoryReservationId()))) {
            throw new IllegalStateException("Checkout immutable data conflicts");
        }
        boolean allowed = switch (previous.state()) {
            case REQUESTING -> next.state() == CheckoutState.OPEN || next.state() == CheckoutState.CANCELLED;
            case OPEN -> next.state() == CheckoutState.OPEN || next.state() == CheckoutState.PROCESSING
                    || next.state() == CheckoutState.CANCELLED || next.state() == CheckoutState.EXPIRED;
            case PROCESSING -> next.state() == CheckoutState.PROCESSING || next.state() == CheckoutState.FINALIZING
                    || next.state() == CheckoutState.OPEN || next.state() == CheckoutState.CANCELLED
                    || next.state() == CheckoutState.EXPIRED;
            case FINALIZING -> next.state() == CheckoutState.COMPLETED || next.state() == CheckoutState.CANCELLED
                    || next.state() == CheckoutState.EXPIRED;
            case COMPLETED, CANCELLED, EXPIRED -> false;
        };
        if (!allowed) {
            throw new IllegalStateException("Checkout state conflicts");
        }
        boolean canQuote = (previous.state() == CheckoutState.REQUESTING && next.state() == CheckoutState.OPEN)
                || (previous.state() == CheckoutState.OPEN && next.state() == CheckoutState.OPEN);
        if (!canQuote && (!Objects.equals(previous.quoteId(), next.quoteId())
                || !Objects.equals(previous.quoteVersion(), next.quoteVersion())
                || !Objects.equals(previous.amounts(), next.amounts())
                || !new HashSet<>(previous.lines()).equals(new HashSet<>(next.lines())))) {
            throw new IllegalStateException("Checkout fixed quote conflicts");
        }
    }

    private JdbcClient.StatementSpec bindParent(JdbcClient.StatementSpec statement, Checkout checkout) {
        CheckoutAmounts amounts = checkout.amounts();
        return statement
                .param("id", checkout.id())
                .param("cart_id", checkout.cartId())
                .param("member_id", checkout.memberId())
                .param("cart_version", checkout.cartVersion())
                .param("state", checkout.state().name())
                .param("inventory_reservation_id", checkout.inventoryReservationId(), Types.OTHER)
                .param("expires_at", timestamp(checkout.expiresAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("delivery_snapshot", encodeDelivery(checkout.deliveryDestination()), Types.VARCHAR)
                .param("requested_points", checkout.requestedPoints())
                .param("quote_id", checkout.quoteId(), Types.OTHER)
                .param("quote_version", checkout.quoteVersion(), Types.BIGINT)
                .param("gross_yen", amounts == null ? null : amounts.grossAmount(), Types.BIGINT)
                .param("tax_yen", amounts == null ? null : amounts.taxAmount(), Types.BIGINT)
                .param("net_yen", amounts == null ? null : amounts.netAmount(), Types.BIGINT)
                .param("discount_yen", amounts == null ? null : amounts.pointDiscountAmount(), Types.BIGINT)
                .param("shipping_yen", amounts == null ? null : amounts.shippingAmount(), Types.BIGINT)
                .param("charge_yen", amounts == null ? null : amounts.chargeAmount(), Types.BIGINT)
                .param("created_at", timestamp(checkout.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("version", checkout.version());
    }

    private void insertLines(Checkout checkout) {
        Map<UUID, CheckoutLine> quoted = checkout.lines().stream()
                .collect(Collectors.toMap(CheckoutLine::lineId, value -> value));
        for (CheckoutSelection selection : checkout.selections()) {
            CheckoutLine fixed = quoted.get(selection.lineId());
            int inserted = jdbcClient.sql("""
                    INSERT INTO ec.checkout_lines (
                    checkout_id,
                    line_id,
                    cart_id,
                    sku_id,
                    quantity,
                    cart_line_version,
                    common_category_id,
                    category_name,
                    sku_name,
                    product_version,
                    price_version_id,
                    tax_version_id,
                    point_rule_version,
                    unit_price_yen,
                    price_type,
                    quote_tax_rate_bps,
                    common_point_earn_allowed,
                    common_point_redeem_allowed,
                    ec_point_earn_allowed,
                    ec_point_redeem_allowed,
                    gross_yen,
                    discount_yen,
                    charge_yen,
                    tax_yen,
                    net_yen,
                    earned_points
                    ) VALUES (
                    :checkout_id,
                    :line_id,
                    :cart_id,
                    :sku_id,
                    :quantity,
                    :cart_line_version,
                    :common_category_id,
                    :category_name,
                    :sku_name,
                    :product_version,
                    :price_version_id,
                    :tax_version_id,
                    :point_rule_version,
                    :unit_price_yen,
                    :price_type,
                    :quote_tax_rate_bps,
                    :common_point_earn_allowed,
                    :common_point_redeem_allowed,
                    :ec_point_earn_allowed,
                    :ec_point_redeem_allowed,
                    :gross_yen,
                    :discount_yen,
                    :charge_yen,
                    :tax_yen,
                    :net_yen,
                    :earned_points
                    )
                    """)
                    .param("checkout_id", selection.checkoutId())
                    .param("line_id", selection.lineId())
                    .param("cart_id", selection.cartId())
                    .param("sku_id", selection.skuId())
                    .param("quantity", selection.quantity())
                    .param("cart_line_version", selection.cartLineVersion())
                    .param("common_category_id", fixed == null ? null : fixed.commonCategoryId(), Types.OTHER)
                    .param("category_name", fixed == null ? null : fixed.categoryName(), Types.VARCHAR)
                    .param("sku_name", fixed == null ? null : fixed.skuName(), Types.VARCHAR)
                    .param("product_version", fixed == null ? null : fixed.productVersion(), Types.BIGINT)
                    .param("price_version_id", fixed == null ? null : fixed.priceVersionId(), Types.OTHER)
                    .param("tax_version_id", fixed == null ? null : fixed.taxVersionId(), Types.OTHER)
                    .param("point_rule_version", fixed == null ? null : fixed.pointRuleVersion(), Types.VARCHAR)
                    .param("unit_price_yen", fixed == null ? null : fixed.priceYen(), Types.BIGINT)
                    .param("price_type", fixed == null ? null : fixed.priceType().name(), Types.VARCHAR)
                    .param("quote_tax_rate_bps", fixed == null ? null : fixed.quoteTaxRateBps(), Types.INTEGER)
                    .param("common_point_earn_allowed", fixed == null ? null : fixed.commonPointEarnAllowed(), Types.BOOLEAN)
                    .param("common_point_redeem_allowed", fixed == null ? null : fixed.commonPointRedeemAllowed(), Types.BOOLEAN)
                    .param("ec_point_earn_allowed", fixed == null ? null : fixed.ecPointEarnAllowed(), Types.BOOLEAN)
                    .param("ec_point_redeem_allowed", fixed == null ? null : fixed.ecPointRedeemAllowed(), Types.BOOLEAN)
                    .param("gross_yen", fixed == null ? null : fixed.grossAmount(), Types.BIGINT)
                    .param("discount_yen", fixed == null ? null : fixed.usedPoints(), Types.BIGINT)
                    .param("charge_yen", fixed == null ? null : fixed.chargeAmount(), Types.BIGINT)
                    .param("tax_yen", fixed == null ? null : fixed.taxAmount(), Types.BIGINT)
                    .param("net_yen", fixed == null ? null : fixed.netAmount(), Types.BIGINT)
                    .param("earned_points", fixed == null ? null : fixed.estimatedEarnedPoints(), Types.BIGINT)
                    .update();
            requireOne(inserted);
        }
    }

    private Optional<Checkout> mapCheckout(ResultSet rows) throws SQLException {
        if (!rows.next()) {
            return Optional.empty();
        }
        UUID id = rows.getObject("parent_id", UUID.class);
        UUID cartId = rows.getObject("parent_cart_id", UUID.class);
        UUID memberId = rows.getObject("parent_member_id", UUID.class);
        long cartVersion = rows.getLong("parent_cart_version");
        CheckoutState state = CheckoutState.valueOf(rows.getString("parent_state"));
        UUID reservation = rows.getObject("parent_inventory_reservation_id", UUID.class);
        Instant expiry = instant(rows, "parent_expires_at");
        DeliveryDestination destination = mapDelivery(rows);
        long points = rows.getLong("parent_requested_points");
        UUID quoteId = rows.getObject("parent_quote_id", UUID.class);
        Long quoteVersion = rows.getObject("parent_quote_version", Long.class);
        long gross = rows.getLong("parent_gross_yen");
        long tax = rows.getLong("parent_tax_yen");
        long net = rows.getLong("parent_net_yen");
        long discount = rows.getLong("parent_discount_yen");
        long shipping = rows.getLong("parent_shipping_yen");
        long charge = rows.getLong("parent_charge_yen");
        Instant createdAt = instant(rows, "parent_created_at");
        long version = rows.getLong("parent_version");
        UUID orderId = state == CheckoutState.COMPLETED ? rows.getObject("accepted_order_id", UUID.class) : null;
        List<CheckoutSelection> selections = new ArrayList<>();
        List<CheckoutLine> lines = new ArrayList<>();
        long earned = 0;
        do {
            UUID lineId = rows.getObject("line_line_id", UUID.class);
            if (lineId != null) {
                CheckoutSelection selection = new CheckoutSelection(rows.getObject("line_checkout_id", UUID.class),
                        lineId, rows.getObject("line_cart_id", UUID.class), rows.getObject("line_sku_id", UUID.class),
                        rows.getLong("line_quantity"), rows.getLong("line_cart_line_version"));
                selections.add(selection);
                if (rows.getObject("line_common_category_id", UUID.class) != null) {
                    CheckoutLine line = mapLine(rows, selection);
                    lines.add(line);
                    earned = Math.addExact(earned, line.estimatedEarnedPoints());
                }
            }
        } while (rows.next());
        CheckoutAmounts amounts = quoteId == null ? null
                : new CheckoutAmounts(gross, discount, shipping, charge, tax, net, earned);
        return Optional.of(new Checkout(id, cartId, memberId, cartVersion, state, reservation, expiry, destination,
                points, quoteId, quoteVersion, amounts, createdAt, version, orderId, selections, lines));
    }

    private static CheckoutLine mapLine(ResultSet rows, CheckoutSelection selection) throws SQLException {
        return new CheckoutLine(selection.checkoutId(), selection.lineId(), selection.cartId(), selection.skuId(),
                selection.quantity(), selection.cartLineVersion(), rows.getObject("line_common_category_id", UUID.class),
                rows.getString("line_category_name"), rows.getString("line_sku_name"), rows.getLong("line_product_version"),
                rows.getLong("line_unit_price_yen"), PriceType.valueOf(rows.getString("line_price_type")),
                rows.getObject("line_price_version_id", UUID.class), rows.getObject("line_tax_version_id", UUID.class),
                rows.getString("line_point_rule_version"), rows.getInt("line_quote_tax_rate_bps"),
                rows.getBoolean("line_common_point_earn_allowed"), rows.getBoolean("line_common_point_redeem_allowed"),
                rows.getBoolean("line_ec_point_earn_allowed"), rows.getBoolean("line_ec_point_redeem_allowed"),
                rows.getLong("line_gross_yen"), rows.getLong("line_discount_yen"), rows.getLong("line_charge_yen"),
                rows.getLong("line_tax_yen"), rows.getLong("line_net_yen"), rows.getLong("line_earned_points"));
    }

    private String encodeDelivery(DeliveryDestination destination) {
        return destination == null ? null : jsonMapper.writeValueAsString(destination);
    }

    private static DeliveryDestination mapDelivery(ResultSet rows) throws SQLException {
        if (!rows.getBoolean("has_delivery_snapshot")) {
            return null;
        }
        if (!rows.getBoolean("valid_delivery_snapshot")) {
            throw new IllegalStateException("Invalid checkout delivery snapshot");
        }
        return new DeliveryDestination(rows.getString("delivery_recipient_name"), rows.getString("delivery_postal_code"),
                rows.getString("delivery_prefecture"), rows.getString("delivery_city"),
                rows.getString("delivery_address_line1"), rows.getString("delivery_address_line2"),
                rows.getString("delivery_phone"));
    }

    private static OffsetDateTime timestamp(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        OffsetDateTime value = rows.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static void requireOne(int count) {
        if (count != 1) {
            throw new IllegalStateException("Checkout insert count conflicts");
        }
    }

    private static void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Checkout write or lock requires a write transaction");
        }
    }
}
