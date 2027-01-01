DO $catalog_contract$
DECLARE
    verification_mode TEXT := current_setting('replica_contract.mode', true);
    contract RECORD;
    actual_columns TEXT[];
    relation_id OID;
    matched_count INTEGER := 0;
    pending_count INTEGER := 0;
BEGIN
    IF verification_mode IS NULL OR verification_mode NOT IN ('source', 'subscriber')
        OR (verification_mode = 'subscriber' AND current_database() <> 'ec_subscriber_contract_fixture')
        OR (verification_mode = 'source' AND current_database() <> 'product_master')
        OR current_setting('replica_contract.expected_marker', true) IS NULL
        OR current_setting('replica_contract.expected_marker', true) !~ '^[0-9a-f]{64}$'
        OR current_setting('replica_contract.fixture_marker', true) IS DISTINCT FROM
            current_setting('replica_contract.expected_marker', true)
        OR NOT EXISTS (
            SELECT 1 FROM pg_database database INNER JOIN pg_roles role ON role.oid = database.datdba
            INNER JOIN pg_db_role_setting setting ON setting.setdatabase = database.oid AND setting.setrole = 0
            WHERE database.datname = current_database()
                AND (role.rolname = current_user OR (
                    verification_mode = 'subscriber' AND role.rolname = 'fixture_admin'
                    AND EXISTS (
                        SELECT 1 FROM pg_namespace namespace
                        INNER JOIN pg_roles schema_owner ON schema_owner.oid = namespace.nspowner
                        WHERE namespace.nspname = 'product_master' AND schema_owner.rolname = current_user
                    )
                ))
                AND setting.setconfig @> ARRAY['replica_contract.fixture_marker='
                    || current_setting('replica_contract.expected_marker', true)]
        )
        OR current_user <> session_user
        OR (verification_mode = 'source' AND current_user <> 'product_master_owner')
        OR (verification_mode = 'subscriber' AND current_user <> 'ec_subscriber_fixture_owner')
        OR EXISTS (
            SELECT 1 FROM pg_roles WHERE rolname = current_user
                AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        )
        OR EXISTS (
            SELECT 1 FROM pg_auth_members INNER JOIN pg_roles ON pg_auth_members.member = pg_roles.oid
            WHERE pg_roles.rolname = current_user
        ) THEN
        RAISE EXCEPTION 'Disposable catalog verification fixture identity mismatch';
    END IF;

    FOR contract IN
        SELECT * FROM (VALUES
            ('products', 'id', FALSE, ARRAY[
                'id:uuid:required', 'code:character varying(64):required', 'name:character varying(200):required',
                'brand_id:uuid:required', 'category_id:uuid:required', 'status:character varying(16):required',
                'version:bigint:required', 'updated_at:timestamp with time zone:required']),
            ('skus', 'id', FALSE, ARRAY[
                'id:uuid:required', 'product_id:uuid:required', 'code:character varying(64):required',
                'jan:character varying(13):nullable', 'color:character varying(64):nullable',
                'size:character varying(64):nullable', 'tax_classification_id:uuid:required',
                'standard_price_yen:bigint:required', 'standard_price_type:character varying(16):required',
                'point_earn_allowed:boolean:required', 'point_redeem_allowed:boolean:required',
                'status:character varying(16):required', 'version:bigint:required',
                'updated_at:timestamp with time zone:required']),
            ('brands', 'id', FALSE, ARRAY[
                'id:uuid:required', 'code:character varying(64):required',
                'name:character varying(100):required', 'status:character varying(16):required',
                'version:bigint:required', 'updated_at:timestamp with time zone:required']),
            ('product_categories', 'id', FALSE, ARRAY[
                'id:uuid:required', 'code:character varying(64):required',
                'name:character varying(100):required', 'parent_id:uuid:nullable',
                'status:character varying(16):required', 'version:bigint:required',
                'updated_at:timestamp with time zone:required']),
            ('tax_classifications', 'id', FALSE, ARRAY[
                'id:uuid:required', 'code:character varying(64):required',
                'name:character varying(100):required', 'status:character varying(16):required',
                'version:bigint:required', 'updated_at:timestamp with time zone:required']),
            ('tax_rates', 'id', TRUE, ARRAY[
                'id:uuid:required', 'tax_classification_id:uuid:required',
                'sales_form:character varying(16):required', 'rate_bps:integer:required',
                'effective_from:date:required', 'effective_to:date:nullable',
                'version:bigint:required', 'updated_at:timestamp with time zone:required']),
            ('replication_heartbeats', 'stream', TRUE, ARRAY[
                'stream:character varying(64):required', 'watermark:bigint:required',
                'published_at:timestamp with time zone:required'])
        ) AS expected(table_name, primary_key, source_pending_allowed, columns)
    LOOP
        SELECT relation.oid INTO relation_id
        FROM pg_class relation INNER JOIN pg_namespace namespace ON namespace.oid = relation.relnamespace
        INNER JOIN pg_roles owner_role ON owner_role.oid = relation.relowner
        WHERE namespace.nspname = 'product_master' AND relation.relname = contract.table_name
            AND relation.relkind = 'r' AND relation.relpersistence = 'p'
            AND relation.relreplident = 'd' AND owner_role.rolname = current_user;

        IF relation_id IS NULL THEN
            IF verification_mode = 'source' AND contract.source_pending_allowed
                AND to_regclass(format('product_master.%I', contract.table_name)) IS NULL THEN
                pending_count := pending_count + 1;
                RAISE NOTICE 'SOURCE PENDING (not implemented): %', contract.table_name;
                CONTINUE;
            END IF;
            RAISE EXCEPTION 'Expected ordinary owner-held default-identity table missing or mismatched: %', contract.table_name;
        END IF;

        SELECT array_agg(attribute.attname::TEXT || ':' || format_type(attribute.atttypid, attribute.atttypmod)
            || CASE WHEN attribute.attnotnull THEN ':required' ELSE ':nullable' END ORDER BY attribute.attnum)
        INTO actual_columns FROM pg_attribute attribute
        WHERE attribute.attrelid = relation_id AND attribute.attnum > 0 AND NOT attribute.attisdropped;

        IF actual_columns IS DISTINCT FROM contract.columns
            OR NOT EXISTS (
                SELECT 1 FROM pg_constraint constraint_definition
                INNER JOIN pg_attribute attribute ON attribute.attrelid = constraint_definition.conrelid
                    AND attribute.attname = contract.primary_key
                WHERE constraint_definition.conrelid = relation_id AND constraint_definition.contype = 'p'
                    AND constraint_definition.conkey = ARRAY[attribute.attnum]
            ) THEN
            RAISE EXCEPTION 'Column or primary key contract mismatch: %', contract.table_name;
        END IF;

        IF contract.table_name IN ('products', 'skus', 'brands', 'product_categories', 'tax_classifications')
            AND NOT EXISTS (
                SELECT 1 FROM pg_index index_definition
                INNER JOIN pg_attribute attribute ON attribute.attrelid = index_definition.indrelid
                    AND attribute.attname = 'code'
                WHERE index_definition.indrelid = relation_id AND index_definition.indisunique
                    AND index_definition.indisvalid AND index_definition.indisready AND index_definition.indislive
                    AND index_definition.indnkeyatts = 1 AND index_definition.indkey[0] = attribute.attnum
                    AND index_definition.indcollation[0] = attribute.attcollation
                    AND index_definition.indpred IS NULL AND index_definition.indexprs IS NULL
            ) THEN
            RAISE EXCEPTION 'Required code uniqueness contract mismatch: %', contract.table_name;
        END IF;

        IF verification_mode = 'subscriber'
            AND EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = relation_id AND contype = 'f') THEN
            RAISE EXCEPTION 'Unexpected subscriber foreign key: %', contract.table_name;
        END IF;
        matched_count := matched_count + 1;
    END LOOP;

    IF verification_mode = 'subscriber' THEN
        IF matched_count <> 7 OR pending_count <> 0 OR EXISTS (
            SELECT 1 FROM pg_class relation INNER JOIN pg_namespace namespace ON namespace.oid = relation.relnamespace
            WHERE namespace.nspname = 'product_master' AND relation.relkind IN ('r', 'p', 'v', 'm', 'f')
                AND relation.relname NOT IN ('products', 'skus', 'brands', 'product_categories',
                    'tax_classifications', 'tax_rates', 'replication_heartbeats')
        ) THEN
            RAISE EXCEPTION 'Subscriber has missing or unapproved relations';
        END IF;
    ELSE
        IF (SELECT count(*) FROM pg_class relation INNER JOIN pg_namespace namespace
            ON namespace.oid = relation.relnamespace
            WHERE namespace.nspname = 'product_master' AND relation.relkind = 'r'
                AND relation.relname IN ('sku_costs', 'master_audits', 'idempotency_records')) <> 3 THEN
            RAISE EXCEPTION 'Source private relation inventory mismatch';
        END IF;
    END IF;

    IF EXISTS (SELECT 1 FROM pg_publication)
        OR EXISTS (SELECT 1 FROM pg_subscription WHERE subdbid = (SELECT oid FROM pg_database WHERE datname = current_database())) THEN
        RAISE EXCEPTION 'Publication or subscription is outside this catalog fixture';
    END IF;

    RAISE NOTICE '% catalog shapes matched: %, source pending: %. No replication verification.', verification_mode,
        matched_count, pending_count;
END;
$catalog_contract$;
