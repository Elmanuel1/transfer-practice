-- What the customer asked for and what it costs. It never changes. The bank column says how the money would leave: through
-- that bank, or, when empty, to another of our accounts.
CREATE TABLE quotes (
    id                          VARCHAR(64)     PRIMARY KEY,
    idempotency_key             VARCHAR(255)    NOT NULL,
    account_id                  VARCHAR(64)     NOT NULL REFERENCES accounts (id),
    amount                      DECIMAL(19, 3)  NOT NULL CHECK (amount > 0),
    currency                    CHAR(3)         NOT NULL,
    counterparty                VARCHAR(255)    NOT NULL,
    counterparty_account_number VARCHAR(34),
    counterparty_bank           VARCHAR(11),
    received_currency           CHAR(3)         NOT NULL,
    payment_date                DATE            NOT NULL,
    max_rate_change_percent     DECIMAL(4, 2)   CHECK (max_rate_change_percent >= 0),
    message                     VARCHAR(140),
    bank                        VARCHAR(32),
    fee                         DECIMAL(19, 3)  NOT NULL CHECK (fee >= 0),
    exchange_rate               DECIMAL(38, 18) NOT NULL CHECK (exchange_rate > 0),
    received_amount             DECIMAL(19, 3)  NOT NULL CHECK (received_amount > 0),
    expires_at                  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT one_quote_per_account_and_key UNIQUE (account_id, idempotency_key)
);

-- A transfer from before this change keeps its id, and its quote gets the same one. Where it was sent at another rate than
-- quoted, only the rate that was used is known.
INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, counterparty, counterparty_account_number,
                    counterparty_bank, received_currency, payment_date, max_rate_change_percent, message, bank, fee,
                    exchange_rate, received_amount, expires_at)
SELECT id, idempotency_key, account_id, amount, currency, counterparty, counterparty_account_number,
       counterparty_bank, received_currency, payment_date, max_rate_change_percent, message, bank, fee,
       exchange_rate, received_amount, quote_expires_at
FROM transfers;

-- These were only quotes. Nothing in the ledger points at them.
DELETE FROM transfers WHERE status = 'QUOTED';

-- One transfer per quote. The exchange rate and the received amount that stay here are the ones that were used.
ALTER TABLE transfers ADD COLUMN quote_id VARCHAR(64) REFERENCES quotes (id);
UPDATE transfers SET quote_id = id;
ALTER TABLE transfers ALTER COLUMN quote_id SET NOT NULL;
ALTER TABLE transfers ADD CONSTRAINT one_transfer_per_quote UNIQUE (quote_id);

ALTER TABLE transfers DROP CONSTRAINT status_fits_the_route;
ALTER TABLE transfers DROP CONSTRAINT one_transfer_per_account_and_key;
DROP INDEX transfers_by_status_and_payment_date;
ALTER TABLE transfers DROP COLUMN idempotency_key;
ALTER TABLE transfers DROP COLUMN account_id;
ALTER TABLE transfers DROP COLUMN amount;
ALTER TABLE transfers DROP COLUMN currency;
ALTER TABLE transfers DROP COLUMN counterparty;
ALTER TABLE transfers DROP COLUMN counterparty_account_number;
ALTER TABLE transfers DROP COLUMN counterparty_bank;
ALTER TABLE transfers DROP COLUMN message;
ALTER TABLE transfers DROP COLUMN payment_date;
ALTER TABLE transfers DROP COLUMN max_rate_change_percent;
ALTER TABLE transfers DROP COLUMN bank;
ALTER TABLE transfers DROP COLUMN fee;
ALTER TABLE transfers DROP COLUMN received_currency;
ALTER TABLE transfers DROP COLUMN quote_expires_at;
CREATE INDEX transfers_by_status ON transfers (status);
