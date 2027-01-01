DO $owner_guard$
BEGIN
    IF current_user <> 'product_master_owner'
        OR NOT EXISTS (
            SELECT 1 FROM pg_database INNER JOIN pg_roles ON pg_database.datdba = pg_roles.oid
            WHERE pg_database.datname = current_database() AND pg_roles.rolname = current_user
        )
        OR NOT EXISTS (
            SELECT 1 FROM pg_namespace INNER JOIN pg_roles ON pg_namespace.nspowner = pg_roles.oid
            WHERE pg_namespace.nspname = 'product_master' AND pg_roles.rolname = current_user
        )
        OR EXISTS (
            SELECT 1 FROM pg_roles WHERE rolname IN ('product_master_owner', 'product_master_app', 'product_master_cleanup')
                AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        )
        OR EXISTS (
            SELECT 1 FROM pg_auth_members INNER JOIN pg_roles ON pg_auth_members.member = pg_roles.oid
            WHERE pg_roles.rolname IN ('product_master_owner', 'product_master_app', 'product_master_cleanup')
        )
        OR (SELECT COUNT(*) FROM pg_tables WHERE schemaname = 'product_master'
            AND tablename IN ('brands', 'product_categories', 'tax_classifications', 'products', 'skus', 'sku_costs',
                'master_audits', 'idempotency_records', 'tax_rates')
            AND tableowner = current_user) <> 9
        OR NOT EXISTS (
            SELECT 1 FROM pg_tables WHERE schemaname = 'public' AND tablename = 'flyway_schema_history'
                AND tableowner = current_user
        ) THEN
        RAISE EXCEPTION 'Product master migration owner prerequisites not satisfied';
    END IF;
END;
$owner_guard$;

CREATE TABLE product_master.replication_heartbeats (
    stream VARCHAR(64) PRIMARY KEY,
    watermark BIGINT NOT NULL,
    published_at TIMESTAMPTZ NOT NULL
);

REVOKE ALL ON TABLE product_master.replication_heartbeats FROM PUBLIC, product_master_app, product_master_cleanup;
