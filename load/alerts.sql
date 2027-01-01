-- The alerts of ALERTS.md that these metrics set off while something was broken. An app sends every 5 seconds here, so the limits are shorter.
CREATE TEMP VIEW during AS SELECT * FROM samples WHERE at BETWEEN :broken AND :repaired;

-- How much each counter grew. One that was not there before began at 0.
CREATE TEMP VIEW growth AS
SELECT app, name, tags, sum(now_at - coalesce(was_at, 0)) AS grew
FROM (SELECT app, instance, name, tags, max(value) AS now_at FROM during GROUP BY app, instance, name, tags) AS now
LEFT JOIN (SELECT instance, name, tags, max(value) AS was_at FROM samples WHERE at < :broken GROUP BY instance, name, tags) AS was
    USING (instance, name, tags)
GROUP BY app, name, tags;

-- An app that stops sends once more, so of each consumer only the last number in 5 seconds counts.
CREATE TEMP VIEW partitions AS
SELECT DISTINCT ON (at / 5000, instance, tags) at, value FROM during
WHERE name = 'kafka.consumer.coordinator.assigned.partitions'
ORDER BY at / 5000, instance, tags, at DESC;

-- The longest time without a sample, for each app, for the writer of the ledger, and for all 54 partitions together. An app can be
-- silent already when the time begins.
CREATE TEMP VIEW silence AS
SELECT who, max(next_at - at) AS ms
FROM (SELECT who, at, lead(at, 1, :repaired::BIGINT) OVER (PARTITION BY who ORDER BY at) AS next_at
      FROM (SELECT app AS who, at FROM during
            UNION ALL SELECT 'the writer', at FROM during WHERE name = 'ledger.writer.active' AND value = 1
            UNION ALL SELECT 'the partitions', min(at) FROM partitions GROUP BY at / 5000 HAVING sum(value) >= 54
            UNION ALL SELECT DISTINCT app, :broken::BIGINT FROM samples
            UNION ALL SELECT unnest(ARRAY['the writer', 'the partitions']), :broken::BIGINT) AS sent) AS gaps
GROUP BY who;

SELECT 'silent: ' || app
FROM unnest(ARRAY['ledger-service', 'ledger-reader', 'exchange-rates', 'transfer-service', 'transfer-consumer', 'scheduler', 'fictional-bank-proxy']) AS app
LEFT JOIN silence ON who = app
WHERE ms IS NULL OR ms > 12000
UNION ALL
SELECT 'nobody writes' WHERE (SELECT ms FROM silence WHERE who = 'the writer') > 12000
UNION ALL
SELECT 'the ledger does not answer' FROM growth
WHERE app = 'transfer-service' AND name = 'ledger.calls' AND tags ->> 'call' = 'Record'
HAVING sum(grew) FILTER (WHERE tags ->> 'result' IN ('no_answer', 'breaker_open')) >= greatest(10, 0.05 * sum(grew))
UNION ALL
SELECT 'customers get errors' FROM growth
WHERE name = 'http.server.requests'
HAVING sum(grew) FILTER (WHERE tags ->> 'status' LIKE '5%') >= greatest(10, 0.05 * sum(grew))
UNION ALL
-- PostgreSQL takes NaN for more than every number.
SELECT 'money waits' WHERE EXISTS (SELECT FROM during WHERE name = 'transfer.requests.oldest.age' AND tags ->> 'request' NOT IN ('SEND_TO_BANK', 'RESULT')
    AND value > 10 AND value <> 'NaN')
UNION ALL
SELECT 'a bank does not answer' WHERE EXISTS (SELECT FROM during WHERE name = 'bank.breaker.open' AND value = 1)
    AND EXISTS (SELECT FROM during WHERE name = 'bank.payments.oldest.age' AND value > 5 AND value <> 'NaN')
UNION ALL
-- It reads one after the other, and waits 5 seconds for each while the database is gone. So not each of them comes up during a fault.
SELECT 'the scheduler cannot read' WHERE EXISTS (SELECT FROM during WHERE app = 'scheduler' AND value = 'NaN'
    AND name IN ('transfer.requests.overdue', 'transfer.requests.oldest.age', 'transfers.oldest.age'))
UNION ALL
SELECT 'a changed balance' WHERE EXISTS (SELECT FROM growth WHERE name = 'ledger.batch.failures' AND tags ->> 'reason' = 'balance_changed' AND grew > 0)
UNION ALL
-- After an instance starts or stops, Kafka shares the partitions out again. That takes some seconds.
SELECT 'transfer-consumer does not read' WHERE (SELECT ms FROM silence WHERE who = 'the partitions') > 17000
UNION ALL
SELECT 'a payment is late' WHERE EXISTS (SELECT FROM during WHERE name = 'transfers.oldest.age' AND tags ->> 'state' = 'due' AND value > 10 AND value <> 'NaN')
UNION ALL
SELECT 'Redis is down' WHERE EXISTS (SELECT FROM growth WHERE name = 'job.turns' AND tags ->> 'result' = 'redis-down' AND grew > 0)
UNION ALL
SELECT 'an error in a log' WHERE EXISTS (SELECT FROM growth WHERE name = 'logback.events' AND tags ->> 'level' = 'error' AND grew > 0)
ORDER BY 1;

SELECT format('measured: %s was silent for %s ms', who, ms) FROM silence ORDER BY ms DESC;
SELECT format('measured: %s calls to the writer with the result %s', grew, tags ->> 'result') FROM growth
WHERE app = 'transfer-service' AND name = 'ledger.calls' AND tags ->> 'call' = 'Record' AND grew > 0 ORDER BY grew DESC;
SELECT DISTINCT ON (tags ->> 'request') format('measured: a %s waited %s s, seen %s s after the fault', tags ->> 'request', value, (at - :broken) / 1000)
FROM during WHERE name = 'transfer.requests.oldest.age' AND value > 0 AND value <> 'NaN' ORDER BY tags ->> 'request', value DESC;
-- The scheduler asks about them only later, so they can explain money that waits. Also from before the fault, when the first calls are slow.
SELECT format('measured: %s times a %s ran out of tries, first seen %s s after the fault', sum(times), request, (min(first_at) - :broken) / 1000)
FROM (SELECT tags ->> 'request' AS request, max(value) AS times, min(at) FILTER (WHERE value > 0) AS first_at
      FROM samples WHERE name = 'transfer.requests.exhausted' AND at <= :repaired GROUP BY instance, tags) AS counted
WHERE times > 0 GROUP BY request ORDER BY request;
