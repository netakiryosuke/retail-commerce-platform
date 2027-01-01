PREPARE advance_heartbeat(VARCHAR) AS
UPDATE product_master.replication_heartbeats
SET watermark = watermark + 1,
    published_at = statement_timestamp()
WHERE stream = $1
    AND watermark >= 0
    AND watermark < 9223372036854775807
    AND published_at <= statement_timestamp()
RETURNING watermark, published_at;
