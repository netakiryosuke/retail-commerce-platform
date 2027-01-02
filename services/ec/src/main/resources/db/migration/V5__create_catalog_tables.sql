CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA public;

CREATE TABLE ec.ec_products (
    id UUID PRIMARY KEY,
    master_product_id UUID NOT NULL UNIQUE,
    title VARCHAR(150) NOT NULL CHECK (char_length(title) > 0),
    description VARCHAR(5000) NOT NULL CHECK (char_length(description) > 0),
    status VARCHAR(32) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUSPENDED', 'RETIRED')),
    published_from TIMESTAMPTZ CHECK (isfinite(published_from)),
    published_to TIMESTAMPTZ CHECK (isfinite(published_to)),
    representative_sku_id UUID,
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    CHECK (published_from IS NULL OR published_to IS NULL OR published_from < published_to),
    CHECK (status = 'DRAFT' OR representative_sku_id IS NOT NULL)
);

CREATE INDEX ec_products_status_published_from_idx ON ec.ec_products (status, published_from);

CREATE TABLE ec.ec_skus (
    ec_product_id UUID NOT NULL REFERENCES ec.ec_products (id),
    sku_id UUID NOT NULL UNIQUE,
    sell_enabled BOOLEAN NOT NULL,
    point_earn_allowed BOOLEAN NOT NULL,
    point_redeem_allowed BOOLEAN NOT NULL,
    state VARCHAR(32) NOT NULL CHECK (state IN ('ACTIVE', 'RETIRED')),
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    PRIMARY KEY (ec_product_id, sku_id)
);

ALTER TABLE ec.ec_products ADD FOREIGN KEY (id, representative_sku_id)
    REFERENCES ec.ec_skus (ec_product_id, sku_id);

CREATE TABLE ec.ec_prices (
    price_id UUID PRIMARY KEY,
    ec_product_id UUID NOT NULL,
    sku_id UUID NOT NULL,
    amount BIGINT NOT NULL CHECK (amount BETWEEN 0 AND 9007199254740991),
    price_type VARCHAR(16) NOT NULL CHECK (price_type IN ('INCLUSIVE', 'EXCLUSIVE')),
    effective_from TIMESTAMPTZ NOT NULL CHECK (isfinite(effective_from)),
    effective_to TIMESTAMPTZ CHECK (isfinite(effective_to)),
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    FOREIGN KEY (ec_product_id, sku_id) REFERENCES ec.ec_skus (ec_product_id, sku_id),
    CHECK (effective_to IS NULL OR effective_from < effective_to),
    EXCLUDE USING GIST (sku_id public.gist_uuid_ops WITH =, tstzrange(effective_from, effective_to, '[)') WITH &&)
);

CREATE TABLE ec.ec_categories (
    id UUID PRIMARY KEY,
    parent_id UUID REFERENCES ec.ec_categories (id),
    code VARCHAR(50) NOT NULL UNIQUE CHECK (char_length(code) > 0),
    name VARCHAR(100) NOT NULL CHECK (char_length(name) > 0),
    display_order INTEGER NOT NULL CHECK (display_order >= 0),
    state VARCHAR(32) NOT NULL CHECK (state IN ('ACTIVE', 'RETIRED')),
    version BIGINT NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991),
    CHECK (id <> parent_id)
);

CREATE TABLE ec.ec_category_links (
    ec_product_id UUID NOT NULL REFERENCES ec.ec_products (id),
    category_id UUID NOT NULL REFERENCES ec.ec_categories (id),
    PRIMARY KEY (ec_product_id, category_id)
);
CREATE INDEX ec_category_links_category_idx ON ec.ec_category_links (category_id);

CREATE TABLE ec.catalog_images (
    id UUID PRIMARY KEY,
    object_key VARCHAR(256) NOT NULL UNIQUE,
    mime_type VARCHAR(32) NOT NULL CHECK (mime_type IN ('image/jpeg', 'image/png', 'image/webp')),
    size_bytes BIGINT NOT NULL CHECK (size_bytes BETWEEN 1 AND 9007199254740991),
    sha256 VARCHAR(64) NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    state VARCHAR(32) NOT NULL CHECK (state IN ('PENDING', 'READY', 'FAILED')),
    created_at TIMESTAMPTZ NOT NULL CHECK (isfinite(created_at))
);

CREATE TABLE ec.ec_image_links (
    ec_product_id UUID NOT NULL REFERENCES ec.ec_products (id),
    image_id UUID NOT NULL REFERENCES ec.catalog_images (id),
    position INTEGER NOT NULL CHECK (position >= 0),
    sku_id UUID,
    PRIMARY KEY (ec_product_id, image_id, position),
    FOREIGN KEY (ec_product_id, sku_id) REFERENCES ec.ec_skus (ec_product_id, sku_id),
    UNIQUE NULLS NOT DISTINCT (ec_product_id, sku_id, position)
);
