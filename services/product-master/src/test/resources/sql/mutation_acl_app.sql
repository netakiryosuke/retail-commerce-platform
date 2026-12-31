DO $identity$
BEGIN
    IF (current_user = 'product_master_app' AND current_database() = 'product_master'
        AND inet_server_addr() = CAST('127.0.0.1' AS inet) AND inet_server_port() = 5432
        AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND
            (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))) IS NOT TRUE THEN
        RAISE EXCEPTION 'Disposable product fixture identity mismatch';
    END IF;
END;
$identity$;
BEGIN;
INSERT INTO product_master.master_audits (id, resource_type, resource_id, version, actor_ref, action, reason_code, occurred_at) VALUES ('018f0000-0000-7000-8000-000000000001', 'PRODUCT', '018f0000-0000-7000-8000-000000000002', 0, 'synthetic', 'CREATED', 'fixture', clock_timestamp());
INSERT INTO product_master.idempotency_records (actor_scope_hash, operation, key_hash, request_digest, digest_key_version, result_id, status, expires_at) VALUES ('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', 'createProduct', 'cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc', 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', 'v1', '018f0000-0000-7000-8000-000000000002', 'SUCCEEDED', clock_timestamp() + INTERVAL '1 day');
INSERT INTO product_master.idempotency_records (actor_scope_hash, operation, key_hash, request_digest, digest_key_version, result_id, status, expires_at) VALUES ('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', 'receiveProductImport', 'dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd', 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', NULL, '018f0000-0000-7000-8000-000000000002', 'SUCCEEDED', clock_timestamp() + INTERVAL '1 day');
UPDATE product_master.idempotency_records SET expires_at = clock_timestamp() + INTERVAL '2 days'
WHERE actor_scope_hash = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa' AND key_hash = 'cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc' AND operation = 'createProduct';
DO $acl$
BEGIN
    BEGIN
        PERFORM id FROM product_master.master_audits;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        UPDATE product_master.master_audits SET reason_code = 'forbidden';
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        DELETE FROM product_master.master_audits;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        TRUNCATE product_master.master_audits;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        ALTER TABLE product_master.master_audits ADD COLUMN forbidden INT;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        DELETE FROM product_master.idempotency_records;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        UPDATE product_master.idempotency_records SET result_id = idempotency_records.result_id;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        TRUNCATE product_master.idempotency_records;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        ALTER TABLE product_master.idempotency_records ADD COLUMN forbidden INT;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        PERFORM product_master.cleanup_expired_mutation_records();
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        PERFORM version FROM public.flyway_schema_history;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        CREATE TABLE product_master.forbidden_test (id INT);
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        CREATE TEMP TABLE forbidden_temp (id INT);
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        DELETE FROM product_master.products;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        INSERT INTO product_master.idempotency_records (actor_scope_hash, operation, key_hash, request_digest, digest_key_version, result_id, status, expires_at) VALUES ('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', 'createProduct', 'eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee', 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', NULL, '018f0000-0000-7000-8000-000000000002', 'SUCCEEDED', clock_timestamp());
        RAISE EXCEPTION 'Missing HMAC key version accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO product_master.idempotency_records (actor_scope_hash, operation, key_hash, request_digest, digest_key_version, result_id, status, expires_at) VALUES ('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', 'receiveProductImport', 'ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff', 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', 'v1', '018f0000-0000-7000-8000-000000000002', 'SUCCEEDED', clock_timestamp());
        RAISE EXCEPTION 'CSV key version accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO product_master.idempotency_records (actor_scope_hash, operation, key_hash, request_digest, digest_key_version, result_id, status, expires_at) VALUES ('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', 'createProduct', 'cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc', 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', 'v1', '018f0000-0000-7000-8000-000000000002', 'SUCCEEDED', clock_timestamp());
        RAISE EXCEPTION 'Duplicate operation accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
END;
$acl$;
ROLLBACK;
