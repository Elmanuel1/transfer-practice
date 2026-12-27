-- Gives a row when Debezium cannot read what transfers wait for. See alert 8 in ALERTS.md.
SELECT 'the slot' AS wrong
WHERE NOT EXISTS (SELECT FROM pg_replication_slots WHERE slot_name = 'waiting_transfers' AND active AND wal_status IN ('reserved', 'extended'))
UNION ALL
SELECT 'the publication'
WHERE NOT EXISTS (SELECT FROM pg_publication_tables WHERE pubname = 'waiting_transfers' AND schemaname = 'public' AND tablename = 'transfers');
