CREATE TABLE mock_psp.refunds (
    id UUID PRIMARY KEY,
    capture_id UUID NOT NULL REFERENCES mock_psp.captures (id),
    merchant_id VARCHAR(128) COLLATE "C" NOT NULL CHECK (char_length(merchant_id) > 0),
    merchant_refund_reference UUID NOT NULL,
    amount BIGINT NOT NULL CHECK (amount BETWEEN 1 AND 9007199254740991),
    currency VARCHAR(3) NOT NULL CHECK (currency = 'JPY'),
    state VARCHAR(32) NOT NULL CHECK (state IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    final_outcome VARCHAR(32) NOT NULL CHECK (final_outcome IN ('SUCCEEDED', 'FAILED')),
    effective_at TIMESTAMPTZ NOT NULL,
    failure_code VARCHAR(128),
    UNIQUE (merchant_id, merchant_refund_reference),
    CHECK (state = 'PENDING' OR state = final_outcome),
    CHECK ((final_outcome = 'SUCCEEDED' AND failure_code IS NULL)
        OR (final_outcome = 'FAILED' AND failure_code IS NOT NULL AND failure_code = 'OPERATION_FAILED'))
);

CREATE INDEX refunds_capture_state_effective_at_idx ON mock_psp.refunds (capture_id, state, effective_at);
