CREATE TABLE ec.carts (
    id UUID PRIMARY KEY,
    owner_member_id UUID,
    capability_hash VARCHAR(64) CHECK (capability_hash ~ '^[0-9a-f]{64}$'),
    capability_key_version VARCHAR(32) CHECK (CHAR_LENGTH(capability_key_version) >= 1),
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    state VARCHAR(32) NOT NULL CHECK (state IN ('ACTIVE', 'CLAIMED', 'EXPIRED')),
    CHECK ((capability_hash IS NULL) = (capability_key_version IS NULL)),
    CHECK (state <> 'CLAIMED' OR owner_member_id IS NOT NULL)
);

CREATE TABLE ec.cart_items (
    cart_id UUID NOT NULL REFERENCES ec.carts (id),
    sku_id UUID NOT NULL,
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 1 AND 9007199254740991),
    line_version BIGINT NOT NULL CHECK (line_version BETWEEN 0 AND 9007199254740991),
    PRIMARY KEY (cart_id, sku_id)
);

CREATE TABLE ec.cart_claims (
    claim_id UUID PRIMARY KEY,
    cart_id UUID NOT NULL UNIQUE REFERENCES ec.carts (id),
    member_id UUID NOT NULL,
    claimed_at TIMESTAMPTZ NOT NULL
);
