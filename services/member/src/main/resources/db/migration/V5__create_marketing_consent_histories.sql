CREATE TABLE public.marketing_consent_histories (
    id UUID PRIMARY KEY,
    member_id UUID NOT NULL REFERENCES public.members (id),
    channel VARCHAR(16) COLLATE "C" NOT NULL CHECK (channel IN ('NEWSLETTER', 'DIRECT_MAIL')),
    granted BOOLEAN NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL,
    member_version BIGINT NOT NULL CHECK (member_version >= 0),
    UNIQUE (member_id, channel, member_version)
);

CREATE INDEX marketing_consent_histories_member_changed_at_idx
    ON public.marketing_consent_histories (member_id, changed_at);
