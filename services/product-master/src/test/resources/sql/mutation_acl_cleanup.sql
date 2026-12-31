DO $identity$
BEGIN
    IF (current_user = 'product_master_cleanup' AND current_database() = 'product_master'
        AND inet_server_addr() = CAST('127.0.0.1' AS inet) AND inet_server_port() = 5432
        AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND
            (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))) IS NOT TRUE THEN
        RAISE EXCEPTION 'Disposable product fixture identity mismatch';
    END IF;
END;
$identity$;
DO $acl$
BEGIN
    BEGIN
        PERFORM result_id FROM product_master.idempotency_records;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        DELETE FROM product_master.idempotency_records;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        PERFORM id FROM product_master.master_audits;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        PERFORM unit_cost_yen FROM product_master.sku_costs;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        ALTER FUNCTION product_master.cleanup_expired_mutation_records() RENAME TO forbidden;
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        CREATE TABLE product_master.forbidden_test (id INT);
        RAISE EXCEPTION 'Unexpected allowed operation';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    IF product_master.cleanup_expired_mutation_records() <> 1 THEN
        RAISE EXCEPTION 'Unexpected cleanup count';
    END IF;
END;
$acl$;
