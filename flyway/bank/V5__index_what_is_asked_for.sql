-- The table is small now, so building an index holds nothing up for long. On a table with many rows, build it CONCURRENTLY.
SET LOCAL lock_timeout = '3s';

-- The payments to send and the questions to the bank are two queues. In one index, each would read past all the rows of the other.
CREATE INDEX payments_to_send ON payments (next_call_at) WHERE next_call = 'SEND';
CREATE INDEX payments_to_ask_about ON payments (next_call_at) WHERE next_call <> 'SEND';
DROP INDEX payments_by_next_call;

-- For the metric that shows how long the oldest open payment has waited.
CREATE INDEX open_payments_by_age ON payments (created_at) WHERE next_call_at IS NOT NULL;
