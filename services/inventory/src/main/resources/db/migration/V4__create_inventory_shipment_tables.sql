CREATE TABLE inventory.inventory_shipments (
    shipment_id UUID PRIMARY KEY,
    reservation_id UUID NOT NULL UNIQUE REFERENCES inventory.inventory_reservations (id),
    order_id UUID NOT NULL UNIQUE,
    shipped_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE inventory.inventory_shipment_lines (
    shipment_id UUID NOT NULL REFERENCES inventory.inventory_shipments (shipment_id),
    sku_id UUID NOT NULL REFERENCES inventory.inventory_balances (sku_id),
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 1 AND 9007199254740991),
    PRIMARY KEY (shipment_id, sku_id)
);
