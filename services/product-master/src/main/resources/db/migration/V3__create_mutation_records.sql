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
            AND tablename IN ('brands', 'product_categories', 'tax_classifications', 'products', 'skus', 'sku_costs')
            AND tableowner = current_user) <> 6
        OR NOT EXISTS (
            SELECT 1 FROM pg_tables WHERE schemaname = 'public' AND tablename = 'flyway_schema_history'
                AND tableowner = current_user
        ) THEN
        RAISE EXCEPTION 'Product master migration owner prerequisites not satisfied';
    END IF;
END;
$owner_guard$;

CREATE TABLE product_master.master_audits (
    id UUID PRIMARY KEY,
    resource_type VARCHAR(32) NOT NULL CHECK (resource_type IN (
        'PRODUCT', 'SKU', 'BRAND', 'PRODUCT_CATEGORY', 'TAX_CLASSIFICATION', 'TAX_RATE', 'SKU_COST'
    )),
    resource_id UUID NOT NULL,
    version BIGINT NOT NULL CHECK (version >= 0),
    actor_ref VARCHAR(200) NOT NULL CHECK (char_length(actor_ref) BETWEEN 1 AND 200),
    action VARCHAR(32) NOT NULL CHECK (action IN ('CREATED', 'UPDATED', 'RETIRED')),
    reason_code VARCHAR(64) NOT NULL CHECK (char_length(reason_code) BETWEEN 1 AND 64),
    occurred_at TIMESTAMPTZ NOT NULL,
    UNIQUE (resource_type, resource_id, version)
);

CREATE INDEX master_audits_resource_history_idx
ON product_master.master_audits (resource_type, resource_id, occurred_at);

CREATE TABLE product_master.idempotency_records (
    actor_scope_hash VARCHAR(64) COLLATE "C" NOT NULL CHECK (actor_scope_hash ~ '^[0-9a-f]{64}$'),
    operation VARCHAR(64) COLLATE "C" NOT NULL CHECK (operation IN (
        'createProduct', 'updateProduct', 'retireProduct', 'createSku', 'updateSku', 'retireSku',
        'createBrand', 'updateBrand', 'retireBrand', 'createProductCategory', 'updateProductCategory',
        'retireProductCategory', 'createTaxClassification', 'updateTaxClassification', 'retireTaxClassification',
        'createTaxRate', 'updateTaxRate', 'createSkuCost', 'updateSkuCost', 'receiveProductImport', 'importProducts'
    )),
    key_hash VARCHAR(64) COLLATE "C" NOT NULL CHECK (key_hash ~ '^[0-9a-f]{64}$'),
    request_digest VARCHAR(64) NOT NULL CHECK (request_digest COLLATE "C" ~ '^[0-9a-f]{64}$'),
    digest_key_version VARCHAR(64) COLLATE "C" CHECK (digest_key_version ~ '^[A-Za-z0-9_-]{1,64}$'),
    result_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status = 'SUCCEEDED'),
    expires_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (actor_scope_hash, operation, key_hash),
    CHECK ((operation IN ('receiveProductImport', 'importProducts') AND digest_key_version IS NULL)
        OR (operation NOT IN ('receiveProductImport', 'importProducts') AND digest_key_version IS NOT NULL))
);

CREATE INDEX idempotency_records_expiry_idx ON product_master.idempotency_records (expires_at, operation);

CREATE FUNCTION product_master.cleanup_expired_mutation_records() RETURNS INTEGER
LANGUAGE plpgsql SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $cleanup$
DECLARE
    cutoff TIMESTAMPTZ := clock_timestamp();
    deleted_rows INTEGER;
BEGIN
    WITH expired AS (
        SELECT actor_scope_hash, operation, key_hash
        FROM product_master.idempotency_records
        WHERE expires_at <= cutoff AND operation NOT IN ('receiveProductImport', 'importProducts')
        ORDER BY expires_at, actor_scope_hash, operation, key_hash
        LIMIT 500
        FOR UPDATE SKIP LOCKED
    )
    DELETE FROM product_master.idempotency_records USING expired
    WHERE idempotency_records.actor_scope_hash = expired.actor_scope_hash
        AND idempotency_records.operation = expired.operation
        AND idempotency_records.key_hash = expired.key_hash;
    GET DIAGNOSTICS deleted_rows = ROW_COUNT;
    RETURN deleted_rows;
END;
$cleanup$;

REVOKE ALL ON SCHEMA product_master FROM PUBLIC, product_master_app, product_master_cleanup;
REVOKE ALL ON DATABASE product_master FROM PUBLIC, product_master_app, product_master_cleanup;
GRANT CONNECT ON DATABASE product_master TO product_master_app, product_master_cleanup;
REVOKE ALL ON SCHEMA public FROM PUBLIC, product_master_app, product_master_cleanup;
REVOKE ALL ON TABLE public.flyway_schema_history FROM PUBLIC, product_master_app, product_master_cleanup;
GRANT USAGE ON SCHEMA product_master TO product_master_app, product_master_cleanup;
REVOKE ALL ON TABLE product_master.brands, product_master.product_categories,
    product_master.tax_classifications, product_master.products, product_master.skus,
    product_master.sku_costs, product_master.master_audits, product_master.idempotency_records
FROM PUBLIC, product_master_app, product_master_cleanup;
GRANT SELECT, INSERT, UPDATE ON TABLE product_master.brands, product_master.product_categories,
    product_master.tax_classifications, product_master.products, product_master.skus,
    product_master.sku_costs TO product_master_app;
GRANT INSERT ON TABLE product_master.master_audits TO product_master_app;
GRANT SELECT, INSERT, UPDATE (expires_at) ON TABLE product_master.idempotency_records TO product_master_app;
REVOKE ALL ON FUNCTION product_master.cleanup_expired_mutation_records() FROM PUBLIC, product_master_app, product_master_cleanup;
GRANT EXECUTE ON FUNCTION product_master.cleanup_expired_mutation_records() TO product_master_cleanup;
