BEGIN;

INSERT INTO mock_psp.payment_customers (id, merchant_id, merchant_reference)
VALUES ('11111111-1111-4111-8111-111111111111', 'fixture-merchant', '22222222-2222-4222-8222-222222222222');
INSERT INTO mock_psp.payment_methods (id, customer_id, mock_instrument_code, state, brand, last_four, created_at)
VALUES ('0195f8ab-1234-7000-8000-000000000001', '11111111-1111-4111-8111-111111111111',
        'MOCK_VISA', 'ACTIVE', 'MOCK VISA', '0001', '2027-01-01T00:00:00Z');
INSERT INTO mock_psp.mock_verifications (id, token_digest, key_version, method_id, expires_at)
VALUES ('0195f8ab-1234-7000-8000-000000000002', repeat('a', 64), 'fixture-key',
        '0195f8ab-1234-7000-8000-000000000001', '2027-01-01T00:05:00Z');
INSERT INTO mock_psp.authorizations
    (id, method_id, merchant_id, merchant_attempt_id, amount, currency, state, final_outcome,
     effective_at, planned_expires_at, expires_at, failure_code, version)
VALUES ('0195f8ab-1234-7000-8000-000000000003', '0195f8ab-1234-7000-8000-000000000001',
        'fixture-merchant', '33333333-3333-4333-8333-333333333333', 9007199254740991, 'JPY', 'PENDING',
        'AUTHORIZED', '2027-01-01T00:00:10Z', '2027-01-01T00:01:10Z', NULL, NULL, 0);
INSERT INTO mock_psp.psp_operations (merchant_id, operation, key_hash, input_hash, result_ref, created_at)
VALUES ('fixture-merchant', 'AUTHORIZE', repeat('b', 64), repeat('c', 64),
        '0195f8ab-1234-7000-8000-000000000003', '2027-01-01T00:00:00Z');

DO $$
BEGIN
    BEGIN
        UPDATE mock_psp.authorizations SET expires_at = planned_expires_at
        WHERE merchant_id = 'fixture-merchant';
        RAISE EXCEPTION 'Pending authorization exposed an actual expiry';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE mock_psp.authorizations SET planned_expires_at = effective_at
        WHERE merchant_id = 'fixture-merchant';
        RAISE EXCEPTION 'Invalid planned expiry was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE mock_psp.authorizations SET amount = 0 WHERE merchant_id = 'fixture-merchant';
        RAISE EXCEPTION 'Zero authorization amount was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE mock_psp.mock_verifications SET used_at = expires_at
        WHERE id = '0195f8ab-1234-7000-8000-000000000002';
        RAISE EXCEPTION 'Verification at expiry was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO mock_psp.psp_operations (merchant_id, operation, key_hash, input_hash, result_ref, created_at)
        VALUES ('fixture-merchant', 'AUTHORIZE', repeat('d', 64), repeat('e', 64),
                '0195f8ab-1234-7000-8000-000000000003', '2027-01-01T00:00:00Z');
        RAISE EXCEPTION 'Duplicate authorization operation result was accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO mock_psp.authorizations
            (id, method_id, merchant_id, merchant_attempt_id, amount, currency, state, final_outcome,
             effective_at, planned_expires_at, expires_at, failure_code, version)
        VALUES ('0195f8ab-1234-7000-8000-000000000004', '0195f8ab-1234-7000-8000-000000000001',
                'fixture-merchant', '33333333-3333-4333-8333-333333333333', 1000, 'JPY', 'PENDING',
                'AUTHORIZED', '2027-01-01T00:00:10Z', '2027-01-01T00:01:10Z', NULL, NULL, 0);
        RAISE EXCEPTION 'Duplicate merchant attempt was accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'mock_psp' AND column_name IN ('pan', 'cvc', 'verification_token', 'raw_token')
    ) THEN
        RAISE EXCEPTION 'Sensitive raw payment data column exists';
    END IF;
END
$$;

UPDATE mock_psp.mock_verifications SET used_at = '2027-01-01T00:00:00Z'
WHERE id = '0195f8ab-1234-7000-8000-000000000002';
UPDATE mock_psp.authorizations SET state = 'AUTHORIZED', expires_at = planned_expires_at, version = 1
WHERE merchant_id = 'fixture-merchant';

ROLLBACK;
