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
                'master_audits', 'idempotency_records', 'tax_rates', 'replication_heartbeats')
            AND tableowner = current_user) <> 10
        OR NOT EXISTS (
            SELECT 1 FROM pg_tables WHERE schemaname = 'public' AND tablename = 'flyway_schema_history'
                AND tableowner = current_user
        ) THEN
        RAISE EXCEPTION 'Product master migration owner prerequisites not satisfied';
    END IF;
END;
$owner_guard$;


ALTER TABLE product_master.brands
    ADD CONSTRAINT brands_code_no_cc CHECK (code COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]'),
    ADD CONSTRAINT brands_name_no_cc CHECK (name COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]');

ALTER TABLE product_master.product_categories
    ADD CONSTRAINT product_categories_code_no_cc CHECK (code COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]'),
    ADD CONSTRAINT product_categories_name_no_cc CHECK (name COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]');

ALTER TABLE product_master.tax_classifications
    ADD CONSTRAINT tax_classifications_code_no_cc CHECK (code COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]'),
    ADD CONSTRAINT tax_classifications_name_no_cc CHECK (name COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]');

ALTER TABLE product_master.products
    ADD CONSTRAINT products_code_no_cc CHECK (code COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]'),
    ADD CONSTRAINT products_name_no_cc CHECK (name COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]');

ALTER TABLE product_master.skus
    ADD CONSTRAINT skus_code_no_cc CHECK (code COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]'),
    ADD CONSTRAINT skus_color_no_cc CHECK (color IS NULL OR color COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]'),
    ADD CONSTRAINT skus_size_no_cc CHECK (size IS NULL OR size COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]');
