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
