INSERT INTO accounts (id, kind) SELECT 'acc_' || n, 'CUSTOMER' FROM generate_series(1, 10000) n;
INSERT INTO accounts (id, kind) VALUES ('outside_1', 'OUTSIDE');
INSERT INTO balances (account_id, currency, starting_balance, balance) SELECT 'acc_' || n, 'USD', 1000000000000, 1000000000000 FROM generate_series(1, 10000) n;
-- Only for the workers with SKIP LOCKED: they need a table to take requests from.
CREATE TABLE requests (id BIGINT PRIMARY KEY, done BOOLEAN NOT NULL DEFAULT FALSE);
INSERT INTO requests SELECT n FROM generate_series(1, 600000) n;
CREATE INDEX requests_to_do ON requests (id) WHERE NOT done;
-- Payments of the past, so PostgreSQL knows what the tables look like when it plans a statement.
INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency, receiver_currency, paying_bank)
SELECT 'TRANSFER', 'old-' || n, 'acc_' || (1 + n % 10000), 'in_transit', 10, 'USD', 'USD', 'PARTNER' FROM generate_series(1, 300000) n;
INSERT INTO ledger_entries (ledger_transaction_id, account_id, other_account_id, description, amount, currency)
SELECT t.id, side.* FROM ledger_transactions t
CROSS JOIN LATERAL (VALUES (t.from_account_id, 'outside_1', 'Transfer', -t.amount, 'USD'), (t.to_account_id, t.from_account_id, 'Transfer', t.amount, 'USD')) side (a, b, d, m, c);
UPDATE balances b SET balance = b.balance + e.total FROM (SELECT account_id, sum(amount) AS total FROM ledger_entries GROUP BY 1) e WHERE e.account_id = b.account_id;
VACUUM ANALYZE;
