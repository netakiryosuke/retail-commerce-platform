DO $identity$
BEGIN
    IF (current_user = 'product_master_owner' AND current_database() = 'product_master'
        AND inet_server_addr() = CAST('127.0.0.1' AS inet) AND inet_server_port() = 5432
        AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND
            (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))) IS NOT TRUE THEN
        RAISE EXCEPTION 'Disposable product fixture identity mismatch';
    END IF;
END;
$identity$;
BEGIN;
INSERT INTO product_master.idempotency_records (actor_scope_hash, operation, key_hash, request_digest, digest_key_version, result_id, status, expires_at) VALUES ('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', 'createProduct', 'cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc', 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', 'v1', '018f0000-0000-7000-8000-000000000002', 'SUCCEEDED', clock_timestamp() - INTERVAL '1 day'),
('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', 'createProduct', 'dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd', 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', 'v2', '018f0000-0000-7000-8000-000000000002', 'SUCCEEDED', clock_timestamp() + INTERVAL '1 day'),
('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', 'receiveProductImport', 'eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee', 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', NULL, '018f0000-0000-7000-8000-000000000002', 'SUCCEEDED', clock_timestamp() - INTERVAL '1 day');
COMMIT;
