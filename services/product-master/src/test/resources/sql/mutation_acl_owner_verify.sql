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
DO $acl$
BEGIN
    IF (SELECT COUNT(*) FROM product_master.idempotency_records WHERE actor_scope_hash = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa') <> 2
        OR NOT EXISTS (SELECT 1 FROM product_master.idempotency_records WHERE key_hash = 'dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd' AND operation = 'createProduct')
        OR NOT EXISTS (SELECT 1 FROM product_master.idempotency_records WHERE key_hash = 'eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee' AND operation = 'receiveProductImport') THEN
        RAISE EXCEPTION 'Cleanup deleted unexpected records';
    END IF;
END;
$acl$;
