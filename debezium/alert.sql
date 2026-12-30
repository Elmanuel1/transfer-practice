-- Gives a row when Debezium cannot read this database: the one of the transfers, or of a bank. See alert 8 in ALERTS.md.
WITH reads AS (
    SELECT * FROM (VALUES ('transfers', 'waiting_transfers'), ('payments', 'payment_status')) AS reads (table_name, slot)
    WHERE to_regclass('public.' || table_name) IS NOT NULL)
SELECT 'the slot' AS wrong FROM reads
WHERE NOT EXISTS (SELECT FROM pg_replication_slots WHERE slot_name = slot AND active AND wal_status IN ('reserved', 'extended'))
UNION ALL
SELECT 'the publication' FROM reads
WHERE NOT EXISTS (SELECT FROM pg_publication_tables WHERE pubname = slot AND schemaname = 'public' AND tablename = table_name)
UNION ALL
SELECT 'the database: it has no table that Debezium reads' WHERE NOT EXISTS (SELECT FROM reads);
