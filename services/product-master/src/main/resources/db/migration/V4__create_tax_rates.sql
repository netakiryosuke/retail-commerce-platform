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
                'master_audits', 'idempotency_records')
            AND tableowner = current_user) <> 8
        OR NOT EXISTS (
            SELECT 1 FROM pg_tables WHERE schemaname = 'public' AND tablename = 'flyway_schema_history'
                AND tableowner = current_user
        ) THEN
        RAISE EXCEPTION 'Product master migration owner prerequisites not satisfied';
    END IF;
END;
$owner_guard$;

CREATE TABLE product_master.tax_rates (
    id UUID PRIMARY KEY,
    tax_classification_id UUID NOT NULL REFERENCES product_master.tax_classifications (id),
    sales_form VARCHAR(16) NOT NULL CHECK (sales_form IN ('DELIVERY', 'TAKEOUT', 'DINE_IN')),
    rate_bps INTEGER NOT NULL CHECK (rate_bps BETWEEN 0 AND 10000),
    effective_from DATE NOT NULL,
    effective_to DATE,
    version BIGINT NOT NULL CHECK (version >= 0),
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE (tax_classification_id, sales_form, effective_from),
    CHECK (effective_to IS NULL OR effective_to > effective_from)
);

-- 全期間の非重複は税分類行ロック下のRepositoryで検証する。
CREATE UNIQUE INDEX tax_rates_open_unique
ON product_master.tax_rates (tax_classification_id, sales_form) WHERE effective_to IS NULL;

REVOKE ALL ON TABLE product_master.tax_rates FROM PUBLIC, product_master_app, product_master_cleanup;
GRANT SELECT, INSERT, UPDATE ON TABLE product_master.tax_rates TO product_master_app;
