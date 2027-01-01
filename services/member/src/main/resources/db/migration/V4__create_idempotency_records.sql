CREATE TABLE public.idempotency_records (
    actor_scope_hash VARCHAR(64) COLLATE "C" NOT NULL CHECK (actor_scope_hash ~ '^[0-9a-f]{64}$'),
    operation VARCHAR(64) COLLATE "C" NOT NULL CHECK (operation IN ('REGISTER', 'PROMOTE', 'UPDATE')),
    key_hash VARCHAR(64) COLLATE "C" NOT NULL CHECK (key_hash ~ '^[0-9a-f]{64}$'),
    request_digest VARCHAR(64) COLLATE "C" NOT NULL CHECK (request_digest ~ '^[0-9a-f]{64}$'),
    hash_key_version VARCHAR(32) NOT NULL CHECK (CHAR_LENGTH(hash_key_version) > 0),
    member_id UUID NOT NULL REFERENCES public.members (id),
    result_ref UUID NOT NULL CHECK (result_ref = member_id),
    result_version BIGINT NOT NULL CHECK (result_version >= 0),
    status VARCHAR(32) COLLATE "C" NOT NULL CHECK (status = 'SUCCEEDED'),
    expires_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (actor_scope_hash, operation, key_hash)
);

CREATE INDEX idempotency_records_expiry_idx ON public.idempotency_records (expires_at);
