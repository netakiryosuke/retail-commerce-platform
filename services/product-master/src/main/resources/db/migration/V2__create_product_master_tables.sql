-- Java String.isBlank の空白集合を明示し、DBのロケール差異を避ける。
-- 税率版 (#51) と公開レプリケーション (#53) は別スライス。
CREATE TABLE product_master.brands (
    id UUID PRIMARY KEY,
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE CHECK (code COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    name VARCHAR(100) NOT NULL CHECK (name COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'RETIRED')),
    version BIGINT NOT NULL CHECK (version >= 0),
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_master.product_categories (
    id UUID PRIMARY KEY,
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE CHECK (code COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    name VARCHAR(100) NOT NULL CHECK (name COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    parent_id UUID REFERENCES product_master.product_categories (id),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'RETIRED')),
    version BIGINT NOT NULL CHECK (version >= 0),
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK (parent_id IS NULL OR parent_id <> id)
);

CREATE TABLE product_master.tax_classifications (
    id UUID PRIMARY KEY,
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE CHECK (code COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    name VARCHAR(100) NOT NULL CHECK (name COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'RETIRED')),
    version BIGINT NOT NULL CHECK (version >= 0),
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_master.products (
    id UUID PRIMARY KEY,
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE CHECK (code COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    name VARCHAR(200) NOT NULL CHECK (name COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    brand_id UUID NOT NULL REFERENCES product_master.brands (id),
    category_id UUID NOT NULL REFERENCES product_master.product_categories (id),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'RETIRED')),
    version BIGINT NOT NULL CHECK (version >= 0),
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_master.skus (
    id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES product_master.products (id),
    code VARCHAR(64) COLLATE "C" NOT NULL UNIQUE CHECK (code COLLATE "C" ~ U&'[^\0009-\000D\001C-\0020\1680\2000-\2006\2008-\200A\2028-\2029\205F\3000]'),
    jan VARCHAR(13) COLLATE "C",
    color VARCHAR(64) COLLATE "C" CHECK (color IS NULL OR char_length(color) > 0),
    size VARCHAR(64) COLLATE "C" CHECK (size IS NULL OR char_length(size) > 0),
    tax_classification_id UUID NOT NULL REFERENCES product_master.tax_classifications (id),
    standard_price_yen BIGINT NOT NULL CHECK (standard_price_yen BETWEEN 0 AND 9007199254740991),
    standard_price_type VARCHAR(16) NOT NULL CHECK (standard_price_type IN ('INCLUSIVE', 'EXCLUSIVE')),
    point_earn_allowed BOOLEAN NOT NULL,
    point_redeem_allowed BOOLEAN NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'RETIRED')),
    version BIGINT NOT NULL CHECK (version >= 0),
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT skus_variation_unique UNIQUE NULLS NOT DISTINCT (product_id, color, size),
    CONSTRAINT skus_jan_valid CHECK (
        CASE
            WHEN jan IS NULL THEN TRUE
            WHEN jan ~ '^[0-9]{8}$' THEN (
                (substring(jan, 1, 1)::INTEGER + substring(jan, 3, 1)::INTEGER
                + substring(jan, 5, 1)::INTEGER + substring(jan, 7, 1)::INTEGER) * 3
                + substring(jan, 2, 1)::INTEGER + substring(jan, 4, 1)::INTEGER
                + substring(jan, 6, 1)::INTEGER + substring(jan, 8, 1)::INTEGER
            ) % 10 = 0
            WHEN jan ~ '^[0-9]{13}$' THEN (
                (substring(jan, 2, 1)::INTEGER + substring(jan, 4, 1)::INTEGER
                + substring(jan, 6, 1)::INTEGER + substring(jan, 8, 1)::INTEGER
                + substring(jan, 10, 1)::INTEGER + substring(jan, 12, 1)::INTEGER) * 3
                + substring(jan, 1, 1)::INTEGER + substring(jan, 3, 1)::INTEGER
                + substring(jan, 5, 1)::INTEGER + substring(jan, 7, 1)::INTEGER
                + substring(jan, 9, 1)::INTEGER + substring(jan, 11, 1)::INTEGER
                + substring(jan, 13, 1)::INTEGER
            ) % 10 = 0
            ELSE FALSE
        END
    )
);

CREATE UNIQUE INDEX skus_jan_unique ON product_master.skus (jan) WHERE jan IS NOT NULL;
CREATE INDEX skus_product_id_idx ON product_master.skus (product_id);
CREATE INDEX skus_tax_classification_id_idx ON product_master.skus (tax_classification_id);
CREATE INDEX products_brand_id_idx ON product_master.products (brand_id);
CREATE INDEX products_category_id_idx ON product_master.products (category_id);
CREATE INDEX product_categories_parent_id_idx ON product_master.product_categories (parent_id);

CREATE TABLE product_master.sku_costs (
    id UUID PRIMARY KEY,
    sku_id UUID NOT NULL REFERENCES product_master.skus (id),
    unit_cost_yen BIGINT NOT NULL CHECK (unit_cost_yen BETWEEN 0 AND 9007199254740991),
    effective_from TIMESTAMPTZ NOT NULL,
    effective_to TIMESTAMPTZ,
    version BIGINT NOT NULL CHECK (version >= 0),
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE (sku_id, effective_from),
    CHECK (effective_to IS NULL OR effective_to > effective_from)
);

-- 全期間の非重複はSKU行ロック下のRepositoryで検証する。公開中の版はDBでも一意とする。
CREATE UNIQUE INDEX sku_costs_open_unique ON product_master.sku_costs (sku_id) WHERE effective_to IS NULL;
REVOKE ALL ON TABLE product_master.sku_costs FROM PUBLIC;
