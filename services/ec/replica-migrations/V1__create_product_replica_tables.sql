BEGIN;

SET LOCAL search_path TO pg_catalog;

DO $owner_guard$
BEGIN
    IF current_setting('ec_replica.expected_database', true) IS DISTINCT FROM current_database()
        OR current_setting('ec_replica.expected_owner', true) IS DISTINCT FROM current_user
        OR current_database() = 'product_master'
        OR current_user = 'ec_app'
        OR has_database_privilege(current_user, current_database(), 'CREATE')
        OR EXISTS (
            SELECT 1 FROM pg_roles WHERE rolname = current_user
                AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        )
        OR EXISTS (
            SELECT 1 FROM pg_auth_members INNER JOIN pg_roles ON pg_auth_members.member = pg_roles.oid
            WHERE pg_roles.rolname = current_user
        )
        OR EXISTS (
            SELECT 1 FROM pg_database INNER JOIN pg_roles ON pg_roles.oid = pg_database.datdba
            WHERE datname = current_database() AND rolname = current_user
        )
        OR NOT EXISTS (
            SELECT 1 FROM pg_namespace INNER JOIN pg_roles ON pg_roles.oid = pg_namespace.nspowner
            WHERE nspname = 'product_master' AND rolname = current_user
        )
        OR EXISTS (
            SELECT 1 FROM pg_namespace namespace
            CROSS JOIN LATERAL aclexplode(COALESCE(namespace.nspacl, acldefault('n', namespace.nspowner))) acl
            WHERE namespace.nspname = 'product_master' AND acl.grantee <> namespace.nspowner
        )
        OR EXISTS (
            SELECT 1 FROM pg_class INNER JOIN pg_namespace ON pg_namespace.oid = pg_class.relnamespace
            WHERE nspname = 'product_master'
        )
        OR EXISTS (
            SELECT 1 FROM pg_proc INNER JOIN pg_namespace ON pg_namespace.oid = pg_proc.pronamespace
            WHERE nspname = 'product_master'
        )
        OR EXISTS (
            SELECT 1 FROM pg_type INNER JOIN pg_namespace ON pg_namespace.oid = pg_type.typnamespace
            WHERE nspname = 'product_master'
        )
        OR EXISTS (SELECT 1 FROM pg_publication)
        OR EXISTS (SELECT 1 FROM pg_subscription WHERE subdbid = (SELECT oid FROM pg_database WHERE datname = current_database()))
        THEN
        RAISE EXCEPTION 'Subscriber replica owner or target prerequisites not satisfied';
    END IF;
END;
$owner_guard$;

CREATE TABLE product_master.products (
    id UUID PRIMARY KEY,
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE,
    name VARCHAR(200) NOT NULL,
    brand_id UUID NOT NULL,
    category_id UUID NOT NULL,
    status VARCHAR(16) NOT NULL,
    version BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_master.skus (
    id UUID PRIMARY KEY,
    product_id UUID NOT NULL,
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE,
    jan VARCHAR(13),
    color VARCHAR(64),
    size VARCHAR(64),
    tax_classification_id UUID NOT NULL,
    standard_price_yen BIGINT NOT NULL,
    standard_price_type VARCHAR(16) NOT NULL,
    point_earn_allowed BOOLEAN NOT NULL,
    point_redeem_allowed BOOLEAN NOT NULL,
    status VARCHAR(16) NOT NULL,
    version BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_master.brands (
    id UUID PRIMARY KEY,
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    status VARCHAR(16) NOT NULL,
    version BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_master.product_categories (
    id UUID PRIMARY KEY,
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    parent_id UUID,
    status VARCHAR(16) NOT NULL,
    version BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_master.tax_classifications (
    id UUID PRIMARY KEY,
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    status VARCHAR(16) NOT NULL,
    version BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_master.tax_rates (
    id UUID PRIMARY KEY,
    tax_classification_id UUID NOT NULL,
    sales_form VARCHAR(16) NOT NULL,
    rate_bps INTEGER NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    version BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_master.replication_heartbeats (
    stream VARCHAR(64) PRIMARY KEY,
    watermark BIGINT NOT NULL,
    published_at TIMESTAMPTZ NOT NULL
);

DO $acl_guard$
BEGIN
    IF EXISTS (
        SELECT 1 FROM pg_class relation INNER JOIN pg_namespace namespace ON namespace.oid = relation.relnamespace
        CROSS JOIN LATERAL aclexplode(COALESCE(relation.relacl, acldefault('r', relation.relowner))) acl
        WHERE namespace.nspname = 'product_master' AND relation.relkind = 'r'
            AND acl.grantee <> relation.relowner
    ) THEN
        RAISE EXCEPTION 'Unexpected subscriber replica table default privileges';
    END IF;
END;
$acl_guard$;

COMMIT;
