-- The users of the two apps, with the permissions that README.md lists, and the customers of the test.
CREATE ROLE ledger_service LOGIN;
GRANT SELECT ON accounts, balances, ledger_transactions, ledger_entries, refused_payments TO ledger_service;
GRANT INSERT ON accounts, ledger_transactions, ledger_entries, refused_payments TO ledger_service;
GRANT UPDATE (balance) ON balances TO ledger_service;
GRANT USAGE ON SEQUENCE outside_account_number TO ledger_service;
CREATE ROLE ledger_reader LOGIN;
GRANT SELECT ON accounts, balances, ledger_transactions, ledger_entries TO ledger_reader;

INSERT INTO accounts (id, kind) SELECT 'customer_' || number, 'CUSTOMER' FROM generate_series(1, 10000) AS number;
INSERT INTO balances (account_id, currency, starting_balance, balance)
SELECT 'customer_' || number, currency, 1000000, 1000000
FROM generate_series(1, 10000) AS number CROSS JOIN (VALUES ('USD'), ('EUR')) AS money (currency);
INSERT INTO accounts (id, kind) VALUES ('customer_full', 'CUSTOMER');
INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES ('customer_full', 'USD', 9999999999999999, 9999999999999999);

-- What the callers were told. See callers.js.
CREATE TABLE told (asked TEXT, client_id TEXT, answered_at BIGINT, took BIGINT, outcome TEXT);
