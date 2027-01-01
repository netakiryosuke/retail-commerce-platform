DO $identity$
BEGIN
    IF (current_user = 'product_master_owner' AND current_database() = 'product_master'
        AND inet_server_addr() = CAST('127.0.0.1' AS inet) AND inet_server_port() = 5432
        AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND
            (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))) IS NOT TRUE THEN
        RAISE EXCEPTION 'Disposable product fixture identity mismatch';
    END IF;
END;
$identity$;
DO $acl$
BEGIN
    IF (SELECT COUNT(*) FROM product_master.idempotency_records WHERE actor_scope_hash = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa') <> 2
        OR NOT EXISTS (SELECT 1 FROM product_master.idempotency_records WHERE key_hash = 'dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd' AND operation = 'createProduct')
        OR NOT EXISTS (SELECT 1 FROM product_master.idempotency_records WHERE key_hash = 'eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee' AND operation = 'receiveProductImport') THEN
        RAISE EXCEPTION 'Cleanup deleted unexpected records';
    END IF;
END;
$acl$;

BEGIN;

DO $heartbeat_contract$
BEGIN
    IF (SELECT array_agg(attname::TEXT ORDER BY attnum) FROM pg_attribute
        WHERE attrelid = 'product_master.replication_heartbeats'::regclass AND attnum > 0 AND NOT attisdropped)
        IS DISTINCT FROM ARRAY['stream', 'watermark', 'published_at']
        OR (SELECT array_agg(format_type(atttypid, atttypmod) ORDER BY attnum) FROM pg_attribute
        WHERE attrelid = 'product_master.replication_heartbeats'::regclass AND attnum > 0 AND NOT attisdropped)
        IS DISTINCT FROM ARRAY['character varying(64)', 'bigint', 'timestamp with time zone']
        OR EXISTS (
            SELECT 1 FROM pg_attribute WHERE attrelid = 'product_master.replication_heartbeats'::regclass
                AND attnum > 0 AND NOT attisdropped AND NOT attnotnull
        )
        OR NOT EXISTS (
            SELECT 1 FROM pg_constraint WHERE conrelid = 'product_master.replication_heartbeats'::regclass
                AND contype = 'p' AND conkey = ARRAY[1]::SMALLINT[]
        )
        OR NOT EXISTS (
            SELECT 1 FROM pg_class relation INNER JOIN pg_roles owner_role ON owner_role.oid = relation.relowner
            WHERE relation.oid = 'product_master.replication_heartbeats'::regclass
                AND owner_role.rolname = current_user AND relation.relreplident = 'd'
        ) THEN
        RAISE EXCEPTION 'Heartbeat shape, ownership or replication identity is inconsistent';
    END IF;
    IF EXISTS (
        SELECT 1 FROM pg_class relation
        CROSS JOIN LATERAL aclexplode(coalesce(relation.relacl, acldefault('r', relation.relowner))) privilege
        WHERE relation.oid = 'product_master.replication_heartbeats'::regclass AND privilege.grantee = 0
    ) OR has_table_privilege('product_master_app', 'product_master.replication_heartbeats',
        'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,MAINTAIN')
        OR has_table_privilege('product_master_cleanup', 'product_master.replication_heartbeats',
        'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,MAINTAIN') THEN
        RAISE EXCEPTION 'Heartbeat runtime or public privilege is unexpectedly granted';
    END IF;
    IF EXISTS (SELECT 1 FROM product_master.replication_heartbeats) THEN
        RAISE EXCEPTION 'Schema-only migration seeded heartbeat data';
    END IF;
    INSERT INTO product_master.replication_heartbeats (stream, watermark, published_at)
    VALUES ('synthetic-fixture', 1, TIMESTAMPTZ '2027-01-01T00:00:00Z');
    BEGIN
        INSERT INTO product_master.replication_heartbeats (stream, watermark, published_at)
        VALUES ('synthetic-fixture', 2, TIMESTAMPTZ '2027-01-01T00:00:01Z');
        RAISE EXCEPTION 'Duplicate heartbeat stream was accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.replication_heartbeats SET watermark = NULL;
        RAISE EXCEPTION 'Missing heartbeat watermark was accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.replication_heartbeats SET published_at = NULL;
        RAISE EXCEPTION 'Missing heartbeat timestamp was accepted';
    EXCEPTION WHEN not_null_violation THEN NULL;
    END;
    BEGIN
        UPDATE product_master.replication_heartbeats SET stream = repeat('x', 65);
        RAISE EXCEPTION 'Out-of-contract stream length was accepted';
    EXCEPTION WHEN string_data_right_truncation THEN NULL;
    END;
END;
$heartbeat_contract$;

ROLLBACK;
