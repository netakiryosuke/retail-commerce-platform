CREATE TABLE core.order_event_progresses (
    order_id UUID PRIMARY KEY,
    last_sequence BIGINT NOT NULL CHECK (last_sequence BETWEEN 0 AND 9007199254740991),
    state VARCHAR(9) NOT NULL CHECK (state IN ('INITIAL', 'ACCEPTED', 'CANCELLED', 'SHIPPED')),
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK ((state = 'INITIAL' AND last_sequence = 0) OR (state <> 'INITIAL' AND last_sequence >= 1))
);

CREATE TABLE core.inbound_events (
    event_id UUID PRIMARY KEY,
    order_id UUID NOT NULL REFERENCES core.order_event_progresses (order_id),
    order_sequence BIGINT NOT NULL CHECK (order_sequence BETWEEN 1 AND 9007199254740991),
    business_key VARCHAR(200) COLLATE "C" NOT NULL UNIQUE CHECK (char_length(business_key) >= 1),
    payload_hash BYTEA NOT NULL CHECK (octet_length(payload_hash) = 32),
    event_type VARCHAR(14) NOT NULL CHECK (event_type IN ('OrderAccepted', 'OrderCancelled', 'OrderShipped', 'ReturnRefunded')),
    processed_at TIMESTAMPTZ NOT NULL,
    UNIQUE (order_id, order_sequence)
);

CREATE TABLE core.sale_documents (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL UNIQUE,
    source_shipment_id UUID NOT NULL UNIQUE,
    event_id UUID NOT NULL UNIQUE REFERENCES core.inbound_events (event_id),
    business_date DATE NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    posted_at TIMESTAMPTZ NOT NULL,
    gross_amount BIGINT NOT NULL CHECK (gross_amount BETWEEN 0 AND 9007199254740991),
    discount_amount BIGINT NOT NULL CHECK (discount_amount BETWEEN 0 AND 9007199254740991),
    net_amount BIGINT NOT NULL CHECK (net_amount BETWEEN 0 AND 9007199254740991),
    tax_amount BIGINT NOT NULL CHECK (tax_amount BETWEEN 0 AND 9007199254740991),
    card_amount BIGINT NOT NULL CHECK (card_amount BETWEEN 0 AND 9007199254740991),
    CHECK (gross_amount - discount_amount = card_amount),
    CHECK (net_amount + tax_amount = card_amount),
    CHECK (business_date = CAST(occurred_at AT TIME ZONE 'Asia/Tokyo' AS DATE)),
    CHECK (posted_at >= occurred_at)
);

CREATE TABLE core.sale_lines (
    id UUID PRIMARY KEY,
    sale_document_id UUID NOT NULL REFERENCES core.sale_documents (id),
    source_line_id UUID NOT NULL,
    line_type VARCHAR(8) NOT NULL CHECK (line_type IN ('PRODUCT', 'SHIPPING')),
    sku_id UUID,
    common_category_id UUID,
    category_name VARCHAR(200) CHECK (char_length(category_name) >= 1),
    sku_name VARCHAR(200) CHECK (char_length(sku_name) >= 1),
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 1 AND 9007199254740991),
    gross_amount BIGINT NOT NULL CHECK (gross_amount BETWEEN 0 AND 9007199254740991),
    discount_amount BIGINT NOT NULL CHECK (discount_amount BETWEEN 0 AND 9007199254740991),
    net_amount BIGINT NOT NULL CHECK (net_amount BETWEEN 0 AND 9007199254740991),
    tax_amount BIGINT NOT NULL CHECK (tax_amount BETWEEN 0 AND 9007199254740991),
    charge_amount BIGINT NOT NULL CHECK (charge_amount BETWEEN 0 AND 9007199254740991),
    used_points BIGINT NOT NULL CHECK (used_points BETWEEN 0 AND 9007199254740991),
    earned_points BIGINT NOT NULL CHECK (earned_points BETWEEN 0 AND 9007199254740991),
    tax_rate_basis_points INT NOT NULL CHECK (tax_rate_basis_points BETWEEN 0 AND 10000),
    unit_cost BIGINT NOT NULL CHECK (unit_cost BETWEEN 0 AND 9007199254740991),
    cost_version_id UUID,
    cost_version BIGINT CHECK (cost_version >= 0),
    UNIQUE (sale_document_id, source_line_id),
    CHECK (gross_amount - discount_amount = charge_amount),
    CHECK (net_amount + tax_amount = charge_amount),
    CHECK (discount_amount = used_points),
    CHECK (tax_rate_basis_points <> 0 OR tax_amount = 0),
    CHECK (CAST(unit_cost AS NUMERIC) * quantity <= 9007199254740991),
    CHECK (
        (line_type = 'PRODUCT' AND sku_id IS NOT NULL AND common_category_id IS NOT NULL
         AND category_name IS NOT NULL AND sku_name IS NOT NULL AND cost_version_id IS NOT NULL AND cost_version IS NOT NULL)
        OR (line_type = 'SHIPPING' AND sku_id IS NULL AND common_category_id IS NULL
            AND category_name IS NULL AND sku_name IS NULL AND cost_version_id IS NULL AND cost_version IS NULL
            AND quantity = 1 AND used_points = 0 AND earned_points = 0 AND unit_cost = 0)
    )
);

CREATE TABLE core.return_documents (
    id UUID PRIMARY KEY,
    sale_document_id UUID NOT NULL REFERENCES core.sale_documents (id),
    source_return_id UUID NOT NULL UNIQUE,
    event_id UUID NOT NULL UNIQUE REFERENCES core.inbound_events (event_id),
    business_date DATE NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    posted_at TIMESTAMPTZ NOT NULL,
    gross_amount BIGINT NOT NULL CHECK (gross_amount BETWEEN -9007199254740991 AND 0),
    discount_amount BIGINT NOT NULL CHECK (discount_amount BETWEEN -9007199254740991 AND 0),
    net_amount BIGINT NOT NULL CHECK (net_amount BETWEEN -9007199254740991 AND 0),
    tax_amount BIGINT NOT NULL CHECK (tax_amount BETWEEN -9007199254740991 AND 0),
    card_amount BIGINT NOT NULL CHECK (card_amount BETWEEN -9007199254740991 AND 0),
    CHECK (gross_amount - discount_amount = card_amount),
    CHECK (net_amount + tax_amount = card_amount),
    CHECK (business_date = CAST(occurred_at AT TIME ZONE 'Asia/Tokyo' AS DATE)),
    CHECK (posted_at >= occurred_at)
);

CREATE TABLE core.return_lines (
    id UUID PRIMARY KEY,
    return_document_id UUID NOT NULL REFERENCES core.return_documents (id),
    sale_line_id UUID NOT NULL REFERENCES core.sale_lines (id),
    signed_quantity BIGINT NOT NULL CHECK (signed_quantity BETWEEN -9007199254740991 AND -1),
    resellable_quantity BIGINT NOT NULL CHECK (resellable_quantity BETWEEN 0 AND 9007199254740991),
    signed_gross_amount BIGINT NOT NULL CHECK (signed_gross_amount BETWEEN -9007199254740991 AND 0),
    signed_discount_amount BIGINT NOT NULL CHECK (signed_discount_amount BETWEEN -9007199254740991 AND 0),
    signed_charge_amount BIGINT NOT NULL CHECK (signed_charge_amount BETWEEN -9007199254740991 AND 0),
    signed_net_amount BIGINT NOT NULL CHECK (signed_net_amount BETWEEN -9007199254740991 AND 0),
    signed_tax_amount BIGINT NOT NULL CHECK (signed_tax_amount BETWEEN -9007199254740991 AND 0),
    signed_cost_amount BIGINT NOT NULL CHECK (signed_cost_amount BETWEEN -9007199254740991 AND 0),
    used_points_returned BIGINT NOT NULL CHECK (used_points_returned BETWEEN 0 AND 9007199254740991),
    earned_points_revoked BIGINT NOT NULL CHECK (earned_points_revoked BETWEEN 0 AND 9007199254740991),
    return_loss BIGINT NOT NULL CHECK (return_loss BETWEEN 0 AND 9007199254740991),
    UNIQUE (return_document_id, sale_line_id),
    CHECK (signed_gross_amount - signed_discount_amount = signed_charge_amount),
    CHECK (signed_net_amount + signed_tax_amount = signed_charge_amount),
    CHECK (-signed_discount_amount = used_points_returned),
    CHECK (resellable_quantity <= -signed_quantity),
    CHECK (return_loss <= -signed_cost_amount)
);

CREATE INDEX sale_documents_business_date_idx ON core.sale_documents (business_date);
CREATE INDEX sale_lines_sku_idx ON core.sale_lines (sku_id);
CREATE INDEX sale_lines_category_idx ON core.sale_lines (common_category_id);
CREATE INDEX sale_lines_tax_rate_idx ON core.sale_lines (tax_rate_basis_points);
CREATE INDEX return_documents_business_date_idx ON core.return_documents (business_date);
CREATE INDEX return_documents_original_idx ON core.return_documents (sale_document_id);
CREATE INDEX return_lines_original_idx ON core.return_lines (sale_line_id);
