CREATE TABLE inventory.inventory_balances (
    sku_id UUID PRIMARY KEY,
    on_hand BIGINT NOT NULL CHECK (on_hand BETWEEN 0 AND 9007199254740991),
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE inventory.inventory_adjustments (
    id UUID PRIMARY KEY,
    sku_id UUID NOT NULL REFERENCES inventory.inventory_balances (sku_id),
    delta BIGINT NOT NULL CHECK (delta BETWEEN -9007199254740991 AND 9007199254740991 AND delta <> 0),
    resulting_on_hand BIGINT NOT NULL CHECK (resulting_on_hand BETWEEN 0 AND 9007199254740991),
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('RECEIPT', 'CORRECTION')),
    reason_code VARCHAR(128) NOT NULL CHECK (CHAR_LENGTH(reason_code) >= 1),
    actor_ref VARCHAR(128) NOT NULL CHECK (CHAR_LENGTH(actor_ref) >= 1),
    occurred_at TIMESTAMPTZ NOT NULL,
    CHECK (kind <> 'RECEIPT' OR delta > 0),
    CHECK (resulting_on_hand - delta BETWEEN 0 AND 9007199254740991)
);

CREATE INDEX inventory_adjustments_sku_occurred_id
ON inventory.inventory_adjustments (sku_id, occurred_at, id);
