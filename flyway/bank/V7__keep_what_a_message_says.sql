-- A message of the bank is saved first, and changes its payment later. So its row keeps all that the payment needs of it.
SET LOCAL lock_timeout = '3s';

-- The amount has no fixed number of decimals: rounding one that differs could make it fit the payment.
-- A row without a type has nothing left to process: it changed its payment when it came, or it is an answer to a call.
ALTER TABLE bank_messages
    ADD COLUMN type                    VARCHAR(64),
    ADD COLUMN amount                  NUMERIC,
    ADD COLUMN currency                VARCHAR(64),
    ADD COLUMN reason_code             VARCHAR(64),
    ADD COLUMN cancellation_request_id VARCHAR(255),
    ADD COLUMN processed_at            TIMESTAMP WITH TIME ZONE;

-- The table is small now, so building an index holds nothing up for long. On a table with many rows, build it CONCURRENTLY.
CREATE INDEX bank_messages_to_process ON bank_messages (id) WHERE type IS NOT NULL AND processed_at IS NULL;
