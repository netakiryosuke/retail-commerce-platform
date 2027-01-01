CREATE TABLE point.point_reservations (
    id UUID PRIMARY KEY,
    member_id UUID NOT NULL REFERENCES point.point_accounts (member_id),
    reservation_key VARCHAR(128) COLLATE "C" NOT NULL UNIQUE CHECK (char_length(reservation_key) BETWEEN 1 AND 128),
    checkout_id UUID NOT NULL,
    attempt_id UUID NOT NULL,
    order_id UUID,
    amount BIGINT NOT NULL CHECK (amount BETWEEN 1 AND 9007199254740991),
    protected_principal BIGINT NOT NULL CHECK (protected_principal BETWEEN 0 AND amount),
    reserved_at TIMESTAMPTZ NOT NULL,
    epoch BIGINT NOT NULL CHECK (epoch BETWEEN 1 AND 9007199254740991),
    state VARCHAR(16) NOT NULL CHECK (state IN ('HELD', 'CONSUMED', 'RELEASED')),
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    UNIQUE (checkout_id, attempt_id),
    FOREIGN KEY (member_id, epoch) REFERENCES point.point_validity_periods (member_id, epoch),
    CHECK (state = 'HELD' OR protected_principal = 0),
    CHECK (state <> 'CONSUMED' OR order_id IS NOT NULL)
);

CREATE UNIQUE INDEX point_reservations_live_order
ON point.point_reservations (order_id)
WHERE state IN ('HELD', 'CONSUMED') AND order_id IS NOT NULL;

CREATE TABLE point.point_reservation_principal_changes (
    transaction_id UUID NOT NULL REFERENCES point.point_transactions (id),
    reservation_id UUID NOT NULL REFERENCES point.point_reservations (id),
    principal_delta BIGINT NOT NULL CHECK (principal_delta BETWEEN -9007199254740991 AND 9007199254740991
        AND principal_delta <> 0),
    resulting_principal BIGINT NOT NULL CHECK (resulting_principal BETWEEN 0 AND 9007199254740991),
    PRIMARY KEY (transaction_id, reservation_id),
    CHECK (resulting_principal - principal_delta BETWEEN 0 AND 9007199254740991)
);
