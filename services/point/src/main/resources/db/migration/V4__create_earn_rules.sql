CREATE TABLE point.earn_rules (
    id UUID PRIMARY KEY,
    version_code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE CHECK (char_length(version_code) BETWEEN 1 AND 64),
    revision BIGINT NOT NULL CHECK (revision BETWEEN 0 AND 9007199254740991),
    unit_yen BIGINT NOT NULL CHECK (unit_yen BETWEEN 1 AND 9007199254740991),
    points BIGINT NOT NULL CHECK (points BETWEEN 0 AND 9007199254740991),
    effective_from TIMESTAMPTZ NOT NULL CHECK (isfinite(effective_from)),
    effective_to TIMESTAMPTZ,
    actor_ref VARCHAR(128) NOT NULL CHECK (char_length(actor_ref) BETWEEN 1 AND 128),
    reason VARCHAR(64) NOT NULL CHECK (char_length(reason) BETWEEN 1 AND 64),
    CHECK (effective_to IS NULL OR (isfinite(effective_to) AND effective_from < effective_to)),
    EXCLUDE USING GIST (tstzrange(effective_from, effective_to, '[)') WITH &&)
);
