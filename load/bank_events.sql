-- What the bank tells us now, as a config file of curl. The message of a payment says what the bank does with it. A payment that
-- waits is left out, because we are still busy with what the bank told us before. The version before IN_PROGRESS leaves a payment that
-- the bank has as PENDING.
WITH events AS (
    SELECT transfers.id,
           CASE WHEN status = 'SETTLED' THEN 'RETURNED' WHEN message = 'rejected' THEN 'REJECTED' ELSE 'SETTLED' END AS type
    FROM transfers
    JOIN quotes ON quotes.id = transfers.quote_id
    WHERE waiting_for IS NULL AND (status IN ('PENDING', 'IN_PROGRESS') OR (status = 'SETTLED' AND message = 'returned'))
    LIMIT 100
), bodies AS (
    SELECT json_build_object('eventId', type || '_' || id, 'transferId', id, 'type', type,
                             'reasonCode', CASE type WHEN 'REJECTED' THEN 'AC01' WHEN 'RETURNED' THEN 'AC04' END)::TEXT AS body
    FROM events
)
SELECT string_agg(format(E'url = "http://127.0.0.1:%s/bank-events"\njson = "%s"\nmax-time = 5\noutput = "/dev/null"',
                         :api_port, replace(body, '"', '\"')), E'\nnext\n')
FROM bodies
CROSS JOIN generate_series(1, 2);
