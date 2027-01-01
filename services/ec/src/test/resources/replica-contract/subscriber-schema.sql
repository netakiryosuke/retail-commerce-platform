BEGIN;

DO $fixture_guard$
BEGIN
    IF current_database() <> 'ec_subscriber_contract_fixture'
        OR current_user <> 'ec_subscriber_fixture_owner' OR session_user <> 'ec_subscriber_fixture_owner'
        OR current_setting('replica_contract.expected_marker', true) IS NULL
        OR current_setting('replica_contract.expected_marker', true) !~ '^[0-9a-f]{64}$'
        OR current_setting('replica_contract.fixture_marker', true) IS DISTINCT FROM
            current_setting('replica_contract.expected_marker', true)
        OR NOT EXISTS (
            SELECT 1 FROM pg_database database
            INNER JOIN pg_roles role ON role.oid = database.datdba
            INNER JOIN pg_db_role_setting setting ON setting.setdatabase = database.oid AND setting.setrole = 0
            WHERE database.datname = current_database() AND role.rolname = current_user
                AND setting.setconfig @> ARRAY['replica_contract.fixture_marker='
                    || current_setting('replica_contract.expected_marker', true)]
        )
        OR EXISTS (
            SELECT 1 FROM pg_roles WHERE rolname = current_user
                AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        )
        OR EXISTS (
            SELECT 1 FROM pg_auth_members INNER JOIN pg_roles ON pg_auth_members.member = pg_roles.oid
            WHERE pg_roles.rolname = current_user
        )
        OR EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'product_master')
        OR EXISTS (SELECT 1 FROM pg_publication)
        OR EXISTS (SELECT 1 FROM pg_subscription WHERE subdbid = (SELECT oid FROM pg_database WHERE datname = current_database()))
        THEN
        RAISE EXCEPTION 'Disposable subscriber schema fixture verification failed';
    END IF;
END;
$fixture_guard$;

CREATE SCHEMA product_master AUTHORIZATION CURRENT_USER;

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

COMMIT;
