CREATE TABLE mock_psp.payment_customers (
    id UUID PRIMARY KEY,
    merchant_id VARCHAR(128) COLLATE "C" NOT NULL CHECK (char_length(merchant_id) > 0),
    merchant_reference UUID NOT NULL,
    UNIQUE (merchant_id, merchant_reference)
);

CREATE TABLE mock_psp.payment_methods (
    id UUID PRIMARY KEY,
    customer_id UUID NOT NULL REFERENCES mock_psp.payment_customers (id),
    mock_instrument_code VARCHAR(32) NOT NULL,
    state VARCHAR(32) NOT NULL CHECK (state IN ('ACTIVE', 'INACTIVE')),
    brand VARCHAR(128) NOT NULL,
    last_four VARCHAR(4) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CHECK ((mock_instrument_code = 'MOCK_VISA' AND brand = 'MOCK VISA' AND last_four = '0001')
        OR (mock_instrument_code = 'MOCK_MASTERCARD' AND brand = 'MOCK MASTERCARD' AND last_four = '0002')
        OR (mock_instrument_code = 'MOCK_DECLINE' AND brand = 'MOCK DECLINE' AND last_four = '0003'))
);

CREATE INDEX payment_methods_customer_id_idx ON mock_psp.payment_methods (customer_id);

CREATE TABLE mock_psp.mock_verifications (
    id UUID PRIMARY KEY,
    token_digest VARCHAR(64) COLLATE "C" NOT NULL UNIQUE CHECK (token_digest ~ '^[0-9a-f]{64}$'),
    key_version VARCHAR(32) NOT NULL CHECK (char_length(key_version) > 0),
    method_id UUID NOT NULL REFERENCES mock_psp.payment_methods (id),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    CHECK (used_at IS NULL OR (used_at >= expires_at - interval '5 minutes' AND used_at < expires_at))
);

CREATE INDEX mock_verifications_method_id_idx ON mock_psp.mock_verifications (method_id);

CREATE TABLE mock_psp.authorizations (
    id UUID PRIMARY KEY,
    method_id UUID NOT NULL REFERENCES mock_psp.payment_methods (id),
    merchant_id VARCHAR(128) COLLATE "C" NOT NULL CHECK (char_length(merchant_id) > 0),
    merchant_attempt_id UUID NOT NULL,
    amount BIGINT NOT NULL CHECK (amount BETWEEN 1 AND 9007199254740991),
    currency VARCHAR(3) NOT NULL CHECK (currency = 'JPY'),
    state VARCHAR(32) NOT NULL CHECK (state IN (
        'PENDING', 'AUTHORIZED', 'DECLINED', 'EXPIRED', 'VOID_PENDING', 'VOIDED', 'CAPTURE_PENDING', 'CAPTURED')),
    final_outcome VARCHAR(32) NOT NULL CHECK (final_outcome IN ('AUTHORIZED', 'DECLINED')),
    effective_at TIMESTAMPTZ NOT NULL,
    planned_expires_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    failure_code VARCHAR(128),
    version BIGINT NOT NULL CHECK (version >= 0),
    UNIQUE (merchant_id, merchant_attempt_id),
    CHECK ((final_outcome = 'AUTHORIZED' AND planned_expires_at IS NOT NULL
        AND planned_expires_at > effective_at AND failure_code IS NULL)
        OR (final_outcome = 'DECLINED' AND planned_expires_at IS NULL
        AND failure_code IS NOT NULL AND failure_code = 'DECLINED')),
    CHECK ((state = 'PENDING' AND expires_at IS NULL)
        OR (state = 'DECLINED' AND final_outcome = 'DECLINED' AND expires_at IS NULL)
        OR (state NOT IN ('PENDING', 'DECLINED') AND final_outcome = 'AUTHORIZED'
        AND expires_at IS NOT NULL AND expires_at = planned_expires_at))
);

CREATE INDEX authorizations_method_id_idx ON mock_psp.authorizations (method_id);

CREATE TABLE mock_psp.authorization_voids (
    authorization_id UUID PRIMARY KEY REFERENCES mock_psp.authorizations (id),
    state VARCHAR(32) NOT NULL CHECK (state IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    final_outcome VARCHAR(32) NOT NULL CHECK (final_outcome IN ('SUCCEEDED', 'FAILED')),
    effective_at TIMESTAMPTZ NOT NULL,
    failure_code VARCHAR(128),
    CHECK (state = 'PENDING' OR state = final_outcome),
    CHECK ((final_outcome = 'SUCCEEDED' AND failure_code IS NULL)
        OR (final_outcome = 'FAILED' AND failure_code IS NOT NULL AND failure_code = 'OPERATION_FAILED'))
);

CREATE TABLE mock_psp.captures (
    id UUID PRIMARY KEY,
    authorization_id UUID NOT NULL UNIQUE REFERENCES mock_psp.authorizations (id),
    amount BIGINT NOT NULL CHECK (amount BETWEEN 1 AND 9007199254740991),
    currency VARCHAR(3) NOT NULL CHECK (currency = 'JPY'),
    state VARCHAR(32) NOT NULL CHECK (state IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    final_outcome VARCHAR(32) NOT NULL CHECK (final_outcome IN ('SUCCEEDED', 'FAILED')),
    effective_at TIMESTAMPTZ NOT NULL,
    failure_code VARCHAR(128),
    CHECK (state = 'PENDING' OR state = final_outcome),
    CHECK ((final_outcome = 'SUCCEEDED' AND failure_code IS NULL)
        OR (final_outcome = 'FAILED' AND failure_code IS NOT NULL AND failure_code = 'OPERATION_FAILED'))
);

CREATE TABLE mock_psp.psp_operations (
    merchant_id VARCHAR(128) COLLATE "C" NOT NULL CHECK (char_length(merchant_id) > 0),
    operation VARCHAR(64) NOT NULL CHECK (operation IN ('AUTHORIZE', 'VOID', 'CAPTURE')),
    key_hash VARCHAR(64) COLLATE "C" NOT NULL CHECK (key_hash ~ '^[0-9a-f]{64}$'),
    input_hash VARCHAR(64) COLLATE "C" NOT NULL CHECK (input_hash ~ '^[0-9a-f]{64}$'),
    result_ref VARCHAR(128) COLLATE "C" NOT NULL
        CHECK (result_ref ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (merchant_id, operation, key_hash),
    UNIQUE (merchant_id, operation, result_ref)
);
