CREATE TABLE ec.ec_operations (
    id UUID PRIMARY KEY,
    client_scope VARCHAR(128) NOT NULL CHECK (CHAR_LENGTH(client_scope) >= 1),
    operation VARCHAR(64) NOT NULL CHECK (CHAR_LENGTH(operation) >= 1),
    idem_key_hash VARCHAR(64) NOT NULL CHECK (CHAR_LENGTH(idem_key_hash) >= 1),
    input_digest VARCHAR(64) NOT NULL CHECK (CHAR_LENGTH(input_digest) >= 1),
    external_idempotency_key VARCHAR(128) NOT NULL CHECK (CHAR_LENGTH(external_idempotency_key) >= 1),
    checkout_id UUID REFERENCES ec.checkouts (id),
    order_id UUID REFERENCES ec.ec_orders (id),
    return_id UUID,
    closure_request_id UUID,
    kind VARCHAR(200) NOT NULL CHECK (CHAR_LENGTH(kind) >= 1),
    state VARCHAR(32) NOT NULL CHECK (state IN ('PENDING', 'UNKNOWN', 'RETRYING', 'SUCCEEDED', 'FAILED')),
    result_ref VARCHAR(200) CHECK (CHAR_LENGTH(result_ref) >= 1),
    next_attempt_at TIMESTAMPTZ,
    attempt_count INTEGER NOT NULL CHECK (attempt_count >= 0),
    lease_id UUID,
    lease_until TIMESTAMPTZ,
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    last_error_code VARCHAR(200) CHECK (CHAR_LENGTH(last_error_code) >= 1),
    verified_case_reference VARCHAR(200) UNIQUE CHECK (CHAR_LENGTH(verified_case_reference) >= 1),
    UNIQUE (client_scope, operation, idem_key_hash),
    UNIQUE (id, verified_case_reference),
    CHECK ((lease_id IS NULL) = (lease_until IS NULL))
);

CREATE INDEX ec_operations_retry_idx ON ec.ec_operations (state, next_attempt_at);

CREATE TABLE ec.recovery_replays (
    replay_id UUID PRIMARY KEY,
    operation_id UUID NOT NULL,
    actor_ref VARCHAR(200) NOT NULL CHECK (CHAR_LENGTH(actor_ref) >= 1),
    verified_case_reference VARCHAR(200) NOT NULL CHECK (CHAR_LENGTH(verified_case_reference) >= 1),
    reason_code VARCHAR(200) NOT NULL CHECK (CHAR_LENGTH(reason_code) >= 1),
    request_key VARCHAR(128) NOT NULL UNIQUE CHECK (CHAR_LENGTH(request_key) >= 1),
    state VARCHAR(32) NOT NULL CHECK (state IN ('ACCEPTED', 'RUNNING', 'CONFIRMED', 'FAILED')),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (operation_id, verified_case_reference) REFERENCES ec.ec_operations (id, verified_case_reference)
);
