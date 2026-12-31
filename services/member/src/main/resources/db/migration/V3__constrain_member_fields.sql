-- Java String.isBlank の空白コードポイント集合を明示し、DB のロケール差異を避ける。
-- VARCHAR への型変更による末尾空白の切捨ても防ぐため、変更前の全行を検査する。
LOCK TABLE members, registration_consent, identity_link IN ACCESS EXCLUSIVE MODE;

DO $$
DECLARE
    invalid_count bigint;
BEGIN
    SELECT COUNT(*) INTO invalid_count FROM members
    WHERE CHAR_LENGTH(status) > 16;
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'members.status: % invalid rows', invalid_count;
    END IF;

    SELECT COUNT(*) INTO invalid_count FROM members
    WHERE CHAR_LENGTH(name) > 100
        OR (name IS NOT NULL AND name COLLATE "C" !~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'members.name: % invalid rows', invalid_count;
    END IF;

    SELECT COUNT(*) INTO invalid_count FROM members
    WHERE CHAR_LENGTH(kana) > 100
        OR (kana IS NOT NULL AND kana COLLATE "C" !~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'members.kana: % invalid rows', invalid_count;
    END IF;

    SELECT COUNT(*) INTO invalid_count FROM members
    WHERE CHAR_LENGTH(phone) > 32
        OR (phone IS NOT NULL AND phone COLLATE "C" !~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'members.phone: % invalid rows', invalid_count;
    END IF;

    SELECT COUNT(*) INTO invalid_count FROM members
    WHERE CHAR_LENGTH(address) > 500
        OR (address IS NOT NULL AND address COLLATE "C" !~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'members.address: % invalid rows', invalid_count;
    END IF;

    SELECT COUNT(*) INTO invalid_count FROM members
    WHERE CHAR_LENGTH(gender) > 32
        OR (gender IS NOT NULL AND gender COLLATE "C" !~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'members.gender: % invalid rows', invalid_count;
    END IF;

    SELECT COUNT(*) INTO invalid_count FROM registration_consent
    WHERE CHAR_LENGTH(terms_version) > 64
        OR (terms_version IS NOT NULL AND terms_version COLLATE "C" !~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'registration_consent.terms_version: % invalid rows', invalid_count;
    END IF;

    SELECT COUNT(*) INTO invalid_count FROM identity_link
    WHERE CHAR_LENGTH(issuer) > 255
        OR (issuer IS NOT NULL AND issuer COLLATE "C" !~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'identity_link.issuer: % invalid rows', invalid_count;
    END IF;

    SELECT COUNT(*) INTO invalid_count FROM identity_link
    WHERE CHAR_LENGTH(subject) > 255
        OR (subject IS NOT NULL AND subject COLLATE "C" !~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'identity_link.subject: % invalid rows', invalid_count;
    END IF;
END;
$$;

ALTER TABLE registration_consent RENAME TO registration_consents;
ALTER TABLE identity_link RENAME TO identity_links;

ALTER TABLE members
    ALTER COLUMN status TYPE VARCHAR(16),
    ALTER COLUMN name TYPE VARCHAR(100),
    ALTER COLUMN kana TYPE VARCHAR(100),
    ALTER COLUMN phone TYPE VARCHAR(32),
    ALTER COLUMN address TYPE VARCHAR(500),
    ALTER COLUMN gender TYPE VARCHAR(32),
    ADD CONSTRAINT members_name_nonblank CHECK (name COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    ADD CONSTRAINT members_kana_nonblank CHECK (kana COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    ADD CONSTRAINT members_phone_nonblank CHECK (phone COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    ADD CONSTRAINT members_address_nonblank CHECK (address COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    ADD CONSTRAINT members_gender_nonblank CHECK (gender COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');

ALTER TABLE registration_consents
    ALTER COLUMN terms_version TYPE VARCHAR(64),
    ADD CONSTRAINT registration_consents_terms_version_nonblank CHECK (terms_version COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');

ALTER TABLE identity_links
    ALTER COLUMN issuer TYPE VARCHAR(255),
    ALTER COLUMN subject TYPE VARCHAR(255),
    ADD CONSTRAINT identity_links_issuer_nonblank CHECK (issuer COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    ADD CONSTRAINT identity_links_subject_nonblank CHECK (subject COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]');
