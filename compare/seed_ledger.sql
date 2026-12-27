INSERT INTO accounts (id, kind) SELECT 'acc_' || n, 'CUSTOMER' FROM generate_series(1, 10000) n;
INSERT INTO accounts (id, kind) VALUES ('outside_1', 'OUTSIDE');
INSERT INTO balances (account_id, currency, starting_balance, balance) SELECT 'acc_' || n, 'USD', 1000000000000, 1000000000000 FROM generate_series(1, 10000) n;
-- Only for the workers with SKIP LOCKED: they need a table to take requests from.
CREATE TABLE requests (id BIGINT PRIMARY KEY, done BOOLEAN NOT NULL DEFAULT FALSE);
INSERT INTO requests SELECT n FROM generate_series(1, 600000) n;
CREATE INDEX requests_to_do ON requests (id) WHERE NOT done;
VACUUM ANALYZE;
