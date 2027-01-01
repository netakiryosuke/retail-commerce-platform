-- 実業務注文表を代替するものではない。型付き書込と処理権を隔離DBで検証するための最小構造。
CREATE TABLE ec.ec_orders (
    id UUID PRIMARY KEY,
    member_id UUID NOT NULL
);

CREATE TABLE ec.outbox_events (
    event_id UUID PRIMARY KEY,
    order_id UUID NOT NULL REFERENCES ec.ec_orders(id),
    order_sequence BIGINT NOT NULL CHECK (order_sequence BETWEEN 1 AND 9007199254740991),
    business_key VARCHAR(200) NOT NULL UNIQUE CHECK (CHAR_LENGTH(business_key) >= 1),
    event_type VARCHAR(32) NOT NULL CHECK (event_type IN ('OrderAccepted', 'OrderCancelled', 'OrderShipped', 'ReturnRefunded')),
    schema_version INTEGER NOT NULL CHECK (schema_version = 1),
    payload JSONB NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    state VARCHAR(32) NOT NULL CHECK (state IN ('PENDING', 'CLAIMED', 'SENT')),
    attempt_count INTEGER NOT NULL CHECK (attempt_count >= 0),
    next_attempt_at TIMESTAMPTZ NOT NULL,
    lease_id UUID,
    lease_until TIMESTAMPTZ,
    sent_at TIMESTAMPTZ,
    last_error_code VARCHAR(200),
    UNIQUE (order_id, order_sequence),
    CHECK (order_sequence <> 1 OR event_type = 'OrderAccepted'),
    CHECK (order_sequence = 1 OR event_type <> 'OrderAccepted'),
    CHECK ((state = 'CLAIMED') = (lease_id IS NOT NULL)),
    CHECK ((state = 'CLAIMED') = (lease_until IS NOT NULL)),
    CHECK ((state = 'SENT') = (sent_at IS NOT NULL)),
    CHECK (JSONB_TYPEOF(payload) = 'object'),
    CHECK ((payload ->> 'eventId' = CAST(event_id AS VARCHAR)) IS TRUE),
    CHECK ((payload ->> 'orderId' = CAST(order_id AS VARCHAR)) IS TRUE),
    CHECK ((payload -> 'orderSequence' = TO_JSONB(order_sequence)) IS TRUE),
    CHECK ((payload ->> 'businessKey' = business_key) IS TRUE),
    CHECK ((payload ->> 'eventType' = event_type) IS TRUE),
    CHECK ((payload -> 'schemaVersion' = TO_JSONB(schema_version)) IS TRUE),
    CHECK ((payload ->> 'source' = 'ec') IS TRUE),
    CHECK ((CAST(payload ->> 'occurredAt' AS TIMESTAMPTZ) = occurred_at) IS TRUE)
);

CREATE INDEX outbox_events_retry_idx ON ec.outbox_events (state, next_attempt_at);
CREATE INDEX outbox_events_expired_lease_idx ON ec.outbox_events (state, lease_until);
