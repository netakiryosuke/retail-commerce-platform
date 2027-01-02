ALTER TABLE public.members
    ADD COLUMN withdrawn_at TIMESTAMPTZ,
    DROP CONSTRAINT members_check1,
    ADD CONSTRAINT members_status_profile_check CHECK (
        (status = 'PROVISIONAL' AND num_nonnulls(name, kana, birth_date, phone, address, gender) = 0 AND withdrawn_at IS NULL)
        OR (status = 'FULL' AND num_nonnulls(name, kana, birth_date, phone, address) = 5 AND withdrawn_at IS NULL)
        OR (status = 'WITHDRAWN' AND num_nonnulls(name, kana, birth_date, phone, address, gender) = 0 AND withdrawn_at IS NOT NULL)
    );

CREATE TABLE public.withdrawal_requests (
    id UUID PRIMARY KEY,
    member_id UUID NOT NULL REFERENCES public.members (id),
    status VARCHAR(16) COLLATE "C" NOT NULL CHECK (status IN ('PREPARING', 'ABORTING', 'REJECTED', 'COMMITTED')),
    requester_type VARCHAR(16) COLLATE "C" NOT NULL CHECK (requester_type IN ('SELF', 'DELEGATED')),
    actor_ref VARCHAR(255) NOT NULL CHECK (actor_ref COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    case_ref VARCHAR(100) CHECK (case_ref COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    reason_code VARCHAR(64) CHECK (reason_code COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    version BIGINT NOT NULL CHECK (version >= 0),
    expected_member_version BIGINT NOT NULL CHECK (expected_member_version >= 0),
    created_at TIMESTAMPTZ NOT NULL,
    decided_at TIMESTAMPTZ,
    CHECK (requester_type <> 'DELEGATED' OR (case_ref IS NOT NULL AND reason_code IS NOT NULL)),
    CHECK (
        (status IN ('PREPARING', 'ABORTING') AND decided_at IS NULL)
        OR (status IN ('REJECTED', 'COMMITTED') AND decided_at IS NOT NULL AND decided_at >= created_at)
    )
);

CREATE UNIQUE INDEX withdrawal_requests_active_member_idx
    ON public.withdrawal_requests (member_id) WHERE status IN ('PREPARING', 'ABORTING');
