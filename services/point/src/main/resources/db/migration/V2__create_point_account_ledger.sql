CREATE TABLE point.point_accounts (
    member_id UUID PRIMARY KEY,
    balance BIGINT NOT NULL CHECK (balance BETWEEN -9007199254740991 AND 9007199254740991),
    available_principal BIGINT NOT NULL CHECK (available_principal BETWEEN 0 AND 9007199254740991),
    realized_debt BIGINT NOT NULL CHECK (realized_debt BETWEEN 0 AND 9007199254740991),
    reserved BIGINT NOT NULL CHECK (reserved BETWEEN 0 AND 9007199254740991),
    state VARCHAR(16) NOT NULL CHECK (state IN ('ACTIVE', 'PREPARED', 'CLOSED')),
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    current_epoch BIGINT CHECK (current_epoch BETWEEN 1 AND 9007199254740991),
    CHECK (available_principal = 0 OR realized_debt = 0),
    CHECK (state = 'ACTIVE' OR reserved = 0),
    CHECK (state <> 'CLOSED' OR balance = 0),
    CHECK (current_epoch IS NOT NULL OR (available_principal = 0 AND reserved = 0))
);

CREATE TABLE point.point_validity_periods (
    member_id UUID NOT NULL REFERENCES point.point_accounts (member_id),
    epoch BIGINT NOT NULL CHECK (epoch BETWEEN 1 AND 9007199254740991),
    last_earned_on DATE NOT NULL,
    valid_through DATE NOT NULL,
    closed_at TIMESTAMPTZ,
    PRIMARY KEY (member_id, epoch),
    CHECK (valid_through = CAST(last_earned_on + INTERVAL '1 year' AS DATE)),
    CHECK (closed_at IS NULL OR CAST(closed_at AT TIME ZONE 'Asia/Tokyo' AS DATE) > valid_through)
);

CREATE UNIQUE INDEX point_validity_periods_open
ON point.point_validity_periods (member_id) WHERE closed_at IS NULL;

ALTER TABLE point.point_accounts
ADD CONSTRAINT point_accounts_current_epoch_fk FOREIGN KEY (member_id, current_epoch)
REFERENCES point.point_validity_periods (member_id, epoch) DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE point.point_operations (
    operation_key VARCHAR(128) COLLATE "C" PRIMARY KEY CHECK (char_length(operation_key) BETWEEN 1 AND 128),
    member_id UUID NOT NULL,
    account_member_id UUID REFERENCES point.point_accounts (member_id),
    account_version_before BIGINT CHECK (account_version_before BETWEEN 0 AND 9007199254740991),
    account_version_after BIGINT CHECK (account_version_after BETWEEN 1 AND 9007199254740991),
    kind VARCHAR(32) NOT NULL CHECK (kind IN (
        'OrderAccepted', 'OrderShipped', 'OrderCancelled', 'ReturnRefunded',
        'reserve', 'release', 'adjust', 'prepareClosure', 'commitClosure', 'abortClosure'
    )),
    business_key VARCHAR(200) COLLATE "C" CHECK (char_length(business_key) BETWEEN 1 AND 200),
    order_id UUID,
    order_sequence BIGINT CHECK (order_sequence BETWEEN 1 AND 9007199254740991),
    input_hash VARCHAR(64) NOT NULL CHECK (input_hash ~ '^[0-9a-f]{64}$'),
    result_ref VARCHAR(128) NOT NULL CHECK (char_length(result_ref) BETWEEN 1 AND 128),
    completed_at TIMESTAMPTZ NOT NULL,
    CHECK (
        (kind IN ('OrderAccepted', 'OrderShipped', 'OrderCancelled', 'ReturnRefunded')
            AND business_key IS NOT NULL AND order_id IS NOT NULL AND order_sequence IS NOT NULL)
        OR (kind IN ('reserve', 'release', 'adjust', 'prepareClosure', 'commitClosure', 'abortClosure')
            AND order_id IS NULL AND order_sequence IS NULL)
    ),
    CHECK (account_member_id IS NULL OR account_member_id = member_id),
    CHECK (
        (account_version_before IS NULL AND account_version_after IS NULL)
        OR (account_member_id IS NOT NULL AND account_version_before IS NOT NULL
            AND account_version_after IS NOT NULL AND account_version_after > account_version_before)
    ),
    UNIQUE (operation_key, account_member_id),
    UNIQUE (account_member_id, account_version_after),
    UNIQUE (kind, business_key),
    UNIQUE (order_id, order_sequence)
);

CREATE TABLE point.point_transactions (
    id UUID PRIMARY KEY,
    member_id UUID NOT NULL REFERENCES point.point_accounts (member_id),
    operation_key VARCHAR(128) COLLATE "C" NOT NULL,
    sequence INTEGER NOT NULL CHECK (sequence > 0),
    kind VARCHAR(32) NOT NULL CHECK (kind IN (
        'EARN', 'CONSUME', 'RELEASE', 'RESERVE', 'RETURN', 'REVOKE', 'EXPIRE', 'ADJUST', 'WITHDRAW_SETTLE'
    )),
    balance_delta BIGINT NOT NULL CHECK (balance_delta BETWEEN -9007199254740991 AND 9007199254740991),
    reserved_delta BIGINT NOT NULL CHECK (reserved_delta BETWEEN -9007199254740991 AND 9007199254740991),
    available_principal_delta BIGINT NOT NULL CHECK (available_principal_delta BETWEEN -9007199254740991 AND 9007199254740991),
    realized_debt_delta BIGINT NOT NULL CHECK (realized_debt_delta BETWEEN -9007199254740991 AND 9007199254740991),
    resulting_balance BIGINT NOT NULL CHECK (resulting_balance BETWEEN -9007199254740991 AND 9007199254740991),
    resulting_reserved BIGINT NOT NULL CHECK (resulting_reserved BETWEEN 0 AND 9007199254740991),
    epoch BIGINT CHECK (epoch BETWEEN 1 AND 9007199254740991),
    occurred_at TIMESTAMPTZ NOT NULL,
    actor_ref VARCHAR(128) NOT NULL CHECK (char_length(actor_ref) BETWEEN 1 AND 128),
    reason VARCHAR(64) NOT NULL CHECK (char_length(reason) BETWEEN 1 AND 64),
    UNIQUE (operation_key, sequence),
    FOREIGN KEY (operation_key, member_id) REFERENCES point.point_operations (operation_key, account_member_id),
    FOREIGN KEY (member_id, epoch) REFERENCES point.point_validity_periods (member_id, epoch)
);

CREATE INDEX point_transactions_member_history ON point.point_transactions (member_id, occurred_at, id);
