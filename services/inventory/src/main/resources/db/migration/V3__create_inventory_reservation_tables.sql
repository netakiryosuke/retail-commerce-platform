CREATE TABLE inventory.inventory_reservations (
    id UUID PRIMARY KEY,
    checkout_id UUID NOT NULL UNIQUE,
    order_id UUID,
    state VARCHAR(16) NOT NULL CHECK (state IN ('HELD', 'COMMITTED', 'RELEASED', 'SHIPPED', 'EXPIRED')),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    release_reason VARCHAR(32) CHECK (release_reason IN ('PRE_ORDER_COMPENSATION', 'ORDER_CANCELLED')),
    CHECK (expires_at >= created_at AND expires_at <= created_at + INTERVAL '20 minutes'),
    CHECK (
        (state IN ('HELD', 'EXPIRED') AND order_id IS NULL)
        OR (state IN ('COMMITTED', 'SHIPPED') AND order_id IS NOT NULL)
        OR state = 'RELEASED'
    ),
    CHECK ((state = 'RELEASED') = (release_reason IS NOT NULL)),
    CHECK (release_reason <> 'ORDER_CANCELLED' OR order_id IS NOT NULL)
);

CREATE UNIQUE INDEX inventory_reservations_order_id
ON inventory.inventory_reservations (order_id)
WHERE order_id IS NOT NULL;

CREATE INDEX inventory_reservations_state_expires_at
ON inventory.inventory_reservations (state, expires_at);

CREATE TABLE inventory.inventory_reservation_lines (
    reservation_id UUID NOT NULL REFERENCES inventory.inventory_reservations (id),
    sku_id UUID NOT NULL REFERENCES inventory.inventory_balances (sku_id),
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 1 AND 9007199254740991),
    PRIMARY KEY (reservation_id, sku_id)
);

CREATE INDEX inventory_reservation_lines_sku_reservation
ON inventory.inventory_reservation_lines (sku_id, reservation_id);
