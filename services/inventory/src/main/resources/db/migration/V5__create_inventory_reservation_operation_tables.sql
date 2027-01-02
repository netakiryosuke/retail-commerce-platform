CREATE TABLE inventory.inventory_reservation_extensions (
    id UUID PRIMARY KEY,
    reservation_id UUID NOT NULL REFERENCES inventory.inventory_reservations (id),
    attempt_id UUID NOT NULL,
    effective_expires_at TIMESTAMPTZ NOT NULL,
    evaluated_at TIMESTAMPTZ NOT NULL,
    extended BOOLEAN NOT NULL,
    UNIQUE (reservation_id, attempt_id),
    CHECK (effective_expires_at >= evaluated_at + INTERVAL '5 minutes')
);

CREATE TABLE inventory.inventory_operations (
    client_scope VARCHAR(128) NOT NULL CHECK (CHAR_LENGTH(client_scope) >= 1),
    operation VARCHAR(64) NOT NULL CHECK (CHAR_LENGTH(operation) >= 1),
    key_hash VARCHAR(64) NOT NULL CHECK (key_hash ~ '^[0-9a-f]{64}$'),
    input_hash VARCHAR(64) NOT NULL CHECK (input_hash ~ '^[0-9a-f]{64}$'),
    result_ref VARCHAR(128) CHECK (CHAR_LENGTH(result_ref) >= 1),
    result_status VARCHAR(32) NOT NULL CHECK (CHAR_LENGTH(result_status) >= 1),
    completed_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (client_scope, operation, key_hash)
);
