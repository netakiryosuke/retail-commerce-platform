CREATE TABLE ec.checkouts (
    id UUID PRIMARY KEY,
    cart_id UUID NOT NULL REFERENCES ec.carts (id),
    member_id UUID NOT NULL,
    cart_version BIGINT NOT NULL CHECK (cart_version BETWEEN 0 AND 9007199254740991),
    state VARCHAR(32) NOT NULL CHECK (state IN ('REQUESTING', 'OPEN', 'PROCESSING', 'FINALIZING', 'COMPLETED', 'EXPIRED', 'CANCELLED')),
    inventory_reservation_id UUID UNIQUE,
    expires_at TIMESTAMPTZ,
    delivery_snapshot JSONB CHECK (jsonb_typeof(delivery_snapshot) = 'object'),
    requested_points BIGINT NOT NULL CHECK (requested_points BETWEEN 0 AND 9007199254740991),
    quote_id UUID,
    quote_version BIGINT CHECK (quote_version BETWEEN 0 AND 9007199254740991),
    gross_yen BIGINT CHECK (gross_yen BETWEEN 0 AND 9007199254740991),
    tax_yen BIGINT CHECK (tax_yen BETWEEN 0 AND 9007199254740991),
    net_yen BIGINT CHECK (net_yen BETWEEN 0 AND 9007199254740991),
    discount_yen BIGINT CHECK (discount_yen BETWEEN 0 AND 9007199254740991),
    shipping_yen BIGINT CHECK (shipping_yen BETWEEN 0 AND 9007199254740991),
    charge_yen BIGINT CHECK (charge_yen BETWEEN 0 AND 9007199254740991),
    created_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    CHECK (state NOT IN ('COMPLETED', 'EXPIRED', 'CANCELLED') OR delivery_snapshot IS NULL),
    CHECK (state NOT IN ('OPEN', 'PROCESSING', 'FINALIZING', 'COMPLETED') OR (inventory_reservation_id IS NOT NULL AND expires_at IS NOT NULL AND quote_id IS NOT NULL)),
    CHECK ((quote_id IS NULL AND quote_version IS NULL AND gross_yen IS NULL AND tax_yen IS NULL AND net_yen IS NULL AND discount_yen IS NULL AND shipping_yen IS NULL AND charge_yen IS NULL) OR
        (quote_id IS NOT NULL AND quote_version IS NOT NULL AND gross_yen IS NOT NULL AND tax_yen IS NOT NULL AND net_yen IS NOT NULL AND discount_yen IS NOT NULL AND shipping_yen IS NOT NULL AND charge_yen IS NOT NULL)),
    CHECK (gross_yen >= discount_yen AND gross_yen - discount_yen + shipping_yen = charge_yen AND tax_yen + net_yen = charge_yen)
);

CREATE TABLE ec.checkout_lines (
    checkout_id UUID NOT NULL REFERENCES ec.checkouts (id),
    line_id UUID NOT NULL,
    cart_id UUID NOT NULL,
    sku_id UUID NOT NULL,
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 1 AND 9007199254740991),
    cart_line_version BIGINT NOT NULL CHECK (cart_line_version BETWEEN 0 AND 9007199254740991),
    common_category_id UUID,
    category_name VARCHAR(200) CHECK (CHAR_LENGTH(category_name) >= 1),
    sku_name VARCHAR(200) CHECK (CHAR_LENGTH(sku_name) >= 1),
    product_version BIGINT CHECK (product_version BETWEEN 0 AND 9007199254740991),
    price_version_id UUID,
    tax_version_id UUID,
    point_rule_version VARCHAR(200) CHECK (CHAR_LENGTH(point_rule_version) >= 1),
    unit_price_yen BIGINT CHECK (unit_price_yen BETWEEN 0 AND 9007199254740991),
    price_type VARCHAR(16) CHECK (price_type IN ('INCLUSIVE', 'EXCLUSIVE')),
    quote_tax_rate_bps INTEGER CHECK (quote_tax_rate_bps BETWEEN 0 AND 10000),
    common_point_earn_allowed BOOLEAN,
    common_point_redeem_allowed BOOLEAN,
    ec_point_earn_allowed BOOLEAN,
    ec_point_redeem_allowed BOOLEAN,
    gross_yen BIGINT CHECK (gross_yen BETWEEN 0 AND 9007199254740991),
    discount_yen BIGINT CHECK (discount_yen BETWEEN 0 AND 9007199254740991),
    charge_yen BIGINT CHECK (charge_yen BETWEEN 0 AND 9007199254740991),
    tax_yen BIGINT CHECK (tax_yen BETWEEN 0 AND 9007199254740991),
    net_yen BIGINT CHECK (net_yen BETWEEN 0 AND 9007199254740991),
    earned_points BIGINT CHECK (earned_points BETWEEN 0 AND 9007199254740991),
    PRIMARY KEY (checkout_id, line_id),
    UNIQUE (checkout_id, sku_id),
    CHECK ((common_category_id IS NULL AND category_name IS NULL AND sku_name IS NULL AND product_version IS NULL AND price_version_id IS NULL AND tax_version_id IS NULL AND point_rule_version IS NULL AND unit_price_yen IS NULL AND price_type IS NULL AND quote_tax_rate_bps IS NULL AND common_point_earn_allowed IS NULL AND common_point_redeem_allowed IS NULL AND ec_point_earn_allowed IS NULL AND ec_point_redeem_allowed IS NULL AND gross_yen IS NULL AND discount_yen IS NULL AND charge_yen IS NULL AND tax_yen IS NULL AND net_yen IS NULL AND earned_points IS NULL) OR
        (common_category_id IS NOT NULL AND category_name IS NOT NULL AND sku_name IS NOT NULL AND product_version IS NOT NULL AND price_version_id IS NOT NULL AND tax_version_id IS NOT NULL AND point_rule_version IS NOT NULL AND unit_price_yen IS NOT NULL AND price_type IS NOT NULL AND quote_tax_rate_bps IS NOT NULL AND common_point_earn_allowed IS NOT NULL AND common_point_redeem_allowed IS NOT NULL AND ec_point_earn_allowed IS NOT NULL AND ec_point_redeem_allowed IS NOT NULL AND gross_yen IS NOT NULL AND discount_yen IS NOT NULL AND charge_yen IS NOT NULL AND tax_yen IS NOT NULL AND net_yen IS NOT NULL AND earned_points IS NOT NULL)),
    CHECK (gross_yen >= discount_yen AND gross_yen - discount_yen = charge_yen AND tax_yen + net_yen = charge_yen),
    CHECK ((common_point_redeem_allowed AND ec_point_redeem_allowed) OR discount_yen = 0)
);

CREATE TABLE ec.payment_attempts (
    id UUID PRIMARY KEY,
    checkout_id UUID NOT NULL REFERENCES ec.checkouts (id),
    order_candidate_id UUID NOT NULL UNIQUE,
    state VARCHAR(32) NOT NULL CHECK (state IN ('AUTHORIZE_PENDING', 'UNKNOWN', 'AUTHORIZED', 'FINALIZING', 'ACCEPTED', 'VOID_PENDING', 'VOIDED', 'FAILED')),
    quote_id UUID NOT NULL,
    quote_version BIGINT NOT NULL CHECK (quote_version BETWEEN 0 AND 9007199254740991),
    charge_yen BIGINT NOT NULL CHECK (charge_yen BETWEEN 0 AND 9007199254740991),
    points BIGINT NOT NULL CHECK (points BETWEEN 0 AND 9007199254740991),
    payment_method_id UUID,
    psp_authorization_id UUID,
    point_reservation_id UUID,
    point_reservation_decision VARCHAR(32) NOT NULL CHECK (point_reservation_decision IN ('NOT_REQUIRED', 'RESERVATION_ALLOWED', 'NON_ACCEPTANCE_DECIDED', 'ORDER_ACCEPTED', 'ORDER_CANCELLATION_DECIDED')),
    external_operation_keys JSONB NOT NULL CHECK (jsonb_typeof(external_operation_keys) = 'object'),
    process_lease_id UUID,
    process_lease_until TIMESTAMPTZ,
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    created_at TIMESTAMPTZ NOT NULL,
    CHECK ((process_lease_id IS NULL) = (process_lease_until IS NULL)),
    CHECK (charge_yen > 0 OR (payment_method_id IS NULL AND psp_authorization_id IS NULL)),
    CHECK (points > 0 OR point_reservation_id IS NULL)
);

CREATE UNIQUE INDEX payment_attempts_active_checkout ON ec.payment_attempts (checkout_id)
    WHERE state IN ('AUTHORIZE_PENDING', 'UNKNOWN', 'AUTHORIZED', 'FINALIZING', 'VOID_PENDING');

CREATE TABLE ec.ec_orders (
    id UUID PRIMARY KEY,
    order_number VARCHAR(64) NOT NULL CHECK (CHAR_LENGTH(order_number) >= 1) UNIQUE,
    checkout_id UUID NOT NULL UNIQUE REFERENCES ec.checkouts (id),
    attempt_id UUID NOT NULL UNIQUE REFERENCES ec.payment_attempts (id),
    member_id UUID NOT NULL,
    state VARCHAR(32) NOT NULL CHECK (state IN ('ACCEPTED', 'CANCEL_PENDING', 'CANCELLED', 'PREPARING', 'SHIPPING_PENDING', 'PAYMENT_ATTENTION', 'SHIPPED', 'DELIVERED')),
    last_trade_completed_at TIMESTAMPTZ,
    agreed_gross_yen BIGINT NOT NULL CHECK (agreed_gross_yen BETWEEN 0 AND 9007199254740991),
    agreed_charge_yen BIGINT NOT NULL CHECK (agreed_charge_yen BETWEEN 0 AND 9007199254740991),
    agreed_discount_yen BIGINT NOT NULL CHECK (agreed_discount_yen BETWEEN 0 AND 9007199254740991),
    agreed_shipping_yen BIGINT NOT NULL CHECK (agreed_shipping_yen BETWEEN 0 AND 9007199254740991),
    point_total BIGINT NOT NULL CHECK (point_total BETWEEN 0 AND 9007199254740991),
    earned_rule_version VARCHAR(200) NOT NULL CHECK (CHAR_LENGTH(earned_rule_version) >= 1),
    psp_authorization_id UUID,
    inventory_reservation_id UUID NOT NULL,
    point_reservation_id UUID,
    accepted_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    CHECK (agreed_gross_yen >= agreed_discount_yen AND agreed_gross_yen - agreed_discount_yen + agreed_shipping_yen = agreed_charge_yen),
    CHECK ((psp_authorization_id IS NULL) = (agreed_charge_yen = 0)),
    CHECK ((point_reservation_id IS NULL) = (point_total = 0)),
    CHECK ((last_trade_completed_at IS NOT NULL) = (state IN ('CANCELLED', 'DELIVERED'))),
    CHECK (last_trade_completed_at >= accepted_at)
);

CREATE INDEX ec_orders_member_accepted ON ec.ec_orders (member_id, accepted_at, id);
CREATE INDEX ec_orders_state ON ec.ec_orders (state);

CREATE TABLE ec.order_lines (
    order_id UUID NOT NULL REFERENCES ec.ec_orders (id),
    line_id UUID NOT NULL,
    source_checkout_line_id UUID NOT NULL,
    sku_id UUID NOT NULL,
    common_category_id UUID NOT NULL,
    category_name VARCHAR(200) NOT NULL CHECK (CHAR_LENGTH(category_name) >= 1),
    sku_name VARCHAR(200) NOT NULL CHECK (CHAR_LENGTH(sku_name) >= 1),
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 1 AND 9007199254740991),
    price_yen BIGINT NOT NULL CHECK (price_yen BETWEEN 0 AND 9007199254740991),
    price_type VARCHAR(16) NOT NULL CHECK (price_type IN ('INCLUSIVE', 'EXCLUSIVE')),
    adopted_price_version_id UUID NOT NULL,
    quote_tax_rate_bps INTEGER NOT NULL CHECK (quote_tax_rate_bps BETWEEN 0 AND 10000),
    point_earn_allowed BOOLEAN NOT NULL,
    point_redeem_allowed BOOLEAN NOT NULL,
    point_rule_version VARCHAR(200) NOT NULL CHECK (CHAR_LENGTH(point_rule_version) >= 1),
    gross_amount BIGINT NOT NULL CHECK (gross_amount BETWEEN 0 AND 9007199254740991),
    used_points BIGINT NOT NULL CHECK (used_points BETWEEN 0 AND 9007199254740991),
    allocated_discount BIGINT NOT NULL CHECK (allocated_discount BETWEEN 0 AND 9007199254740991),
    charge_amount BIGINT NOT NULL CHECK (charge_amount BETWEEN 0 AND 9007199254740991),
    PRIMARY KEY (order_id, line_id),
    UNIQUE (order_id, source_checkout_line_id),
    UNIQUE (order_id, sku_id),
    CHECK (used_points = allocated_discount AND gross_amount >= allocated_discount AND gross_amount - allocated_discount = charge_amount),
    CHECK (point_redeem_allowed OR used_points = 0)
);

CREATE TABLE ec.purchase_admissions (
    admission_id UUID PRIMARY KEY,
    member_id UUID NOT NULL REFERENCES ec.member_trade_gates (member_id),
    checkout_id UUID NOT NULL UNIQUE REFERENCES ec.checkouts (id),
    order_id UUID UNIQUE REFERENCES ec.ec_orders (id),
    state VARCHAR(32) NOT NULL CHECK (state IN ('ACTIVE', 'ORDER_ACTIVE', 'COMPENSATING', 'CLOSED')),
    operation_key VARCHAR(128) NOT NULL CHECK (CHAR_LENGTH(operation_key) >= 1),
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991)
);

CREATE TABLE ec.order_delivery_pii_records (
    order_id UUID PRIMARY KEY REFERENCES ec.ec_orders (id),
    recipient_name VARCHAR(100) CHECK (CHAR_LENGTH(recipient_name) >= 1),
    postal_code VARCHAR(10) CHECK (CHAR_LENGTH(postal_code) >= 1),
    prefecture VARCHAR(20) CHECK (CHAR_LENGTH(prefecture) >= 1),
    city VARCHAR(100) CHECK (CHAR_LENGTH(city) >= 1),
    address_line1 VARCHAR(150) CHECK (CHAR_LENGTH(address_line1) >= 1),
    address_line2 VARCHAR(100) CHECK (CHAR_LENGTH(address_line2) >= 1),
    phone VARCHAR(32) CHECK (CHAR_LENGTH(phone) >= 1),
    masked_at TIMESTAMPTZ,
    CHECK (masked_at IS NOT NULL OR (recipient_name IS NOT NULL AND postal_code IS NOT NULL AND prefecture IS NOT NULL AND city IS NOT NULL AND address_line1 IS NOT NULL AND phone IS NOT NULL))
);
