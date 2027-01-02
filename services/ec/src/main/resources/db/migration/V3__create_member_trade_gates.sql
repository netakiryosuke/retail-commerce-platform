CREATE TABLE ec.member_trade_gates (
    member_id UUID PRIMARY KEY,
    state VARCHAR(32) NOT NULL CHECK (state IN ('ACTIVE', 'PREPARED', 'CLOSED')),
    active_closure_id UUID,
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991)
);
