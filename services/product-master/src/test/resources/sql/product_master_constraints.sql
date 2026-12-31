-- 実PostgreSQLの制約を検証し、検証データは残さない。
BEGIN;

INSERT INTO product_master.brands (id, code, name, status, version, updated_at)
VALUES ('00000000-0000-4000-8000-000000000001', 'B', 'ブランド', 'ACTIVE', 0, now());
INSERT INTO product_master.product_categories (id, code, name, parent_id, status, version, updated_at)
VALUES ('00000000-0000-4000-8000-000000000002', 'C', '分類', NULL, 'ACTIVE', 0, now());
INSERT INTO product_master.tax_classifications (id, code, name, status, version, updated_at)
VALUES ('00000000-0000-4000-8000-000000000003', 'T', '税分類', 'ACTIVE', 0, now());
INSERT INTO product_master.products (id, code, name, brand_id, category_id, status, version, updated_at)
VALUES ('00000000-0000-4000-8000-000000000004', 'P', repeat('🛍', 200),
        '00000000-0000-4000-8000-000000000001', '00000000-0000-4000-8000-000000000002', 'ACTIVE', 0, now());

INSERT INTO product_master.skus (id, product_id, code, jan, color, size, tax_classification_id,
                                 standard_price_yen, standard_price_type, point_earn_allowed,
                                 point_redeem_allowed, status, version, updated_at)
SELECT fixture.id, '00000000-0000-4000-8000-000000000004', fixture.code, fixture.jan, fixture.color,
       fixture.size, '00000000-0000-4000-8000-000000000003', 9007199254740991, 'INCLUSIVE',
       TRUE, FALSE, 'ACTIVE', 0, now()
FROM (VALUES
    ('00000000-0000-4000-8000-000000000011'::UUID, 'S1', '01234565', '赤', 'S'),
    ('00000000-0000-4000-8000-000000000012'::UUID, 'S2', '4006381333931', '赤 ', 'S'),
    ('00000000-0000-4000-8000-000000000013'::UUID, 'S3', NULL, 'é', 's'),
    ('00000000-0000-4000-8000-000000000014'::UUID, 'S4', NULL, U&'e\0301', 's'),
    ('00000000-0000-4000-8000-000000000015'::UUID, 'S5', NULL, NULL, NULL),
    ('00000000-0000-4000-8000-000000000016'::UUID, 'S6', NULL, '赤', 's'),
    ('00000000-0000-4000-8000-000000000017'::UUID, 'S7', NULL, '赤', 'Ｓ')
) AS fixture(id, code, jan, color, size);

INSERT INTO product_master.sku_costs (id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at)
VALUES ('00000000-0000-4000-8000-000000000021', '00000000-0000-4000-8000-000000000011', 0,
        '2027-01-01T00:00:00Z', '2027-02-01T00:00:00Z', 0, now()),
       ('00000000-0000-4000-8000-000000000022', '00000000-0000-4000-8000-000000000011', 9007199254740991,
        '2027-02-01T00:00:00Z', NULL, 0, now());

DO $$
BEGIN
    IF (SELECT count(*) FROM product_master.skus) <> 7 THEN
        RAISE EXCEPTION 'Exact variation fixtures were not preserved';
    END IF;
    BEGIN
        UPDATE product_master.brands SET code = U&'\0020\3000' WHERE code = 'B';
        RAISE EXCEPTION 'Blank master code was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.products SET name = U&'\0009\2000' WHERE code = 'P';
        RAISE EXCEPTION 'Blank product name was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.skus SET color = '赤' WHERE code = 'S2';
        RAISE EXCEPTION 'Exact variation duplicate was accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.skus SET color = NULL, size = NULL WHERE code = 'S2';
        RAISE EXCEPTION 'NULL variation duplicate was accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.skus SET jan = '01234565' WHERE code = 'S2';
        RAISE EXCEPTION 'Duplicate JAN was accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.skus SET jan = '01234566' WHERE code = 'S2';
        RAISE EXCEPTION 'Invalid JAN checksum was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.skus SET color = '' WHERE code = 'S2';
        RAISE EXCEPTION 'Empty optional attribute was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.skus SET standard_price_yen = 9007199254740992 WHERE code = 'S2';
        RAISE EXCEPTION 'Out-of-contract price was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.products SET name = repeat('🛍', 201);
        RAISE EXCEPTION 'Unicode length limit was not enforced';
    EXCEPTION WHEN string_data_right_truncation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.skus SET tax_classification_id = '00000000-0000-4000-8000-000000000099';
        RAISE EXCEPTION 'Unknown tax classification was accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.sku_costs SET effective_to = NULL
        WHERE id = '00000000-0000-4000-8000-000000000021';
        RAISE EXCEPTION 'Two open cost versions were accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.sku_costs SET effective_to = effective_from
        WHERE id = '00000000-0000-4000-8000-000000000021';
        RAISE EXCEPTION 'Empty cost period was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    IF EXISTS (
        SELECT 1
        FROM pg_class relation
        CROSS JOIN LATERAL aclexplode(coalesce(relation.relacl, acldefault('r', relation.relowner))) privilege
        WHERE relation.oid = 'product_master.sku_costs'::regclass AND privilege.grantee = 0
    ) THEN
        RAISE EXCEPTION 'Private costs are granted to PUBLIC';
    END IF;
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = 'product_master' AND table_name IN ('products', 'skus')
          AND column_name LIKE '%cost%'
    ) THEN
        RAISE EXCEPTION 'Private costs have leaked into the product projection';
    END IF;
END
$$;

ROLLBACK;
