-- The users of the two apps, with the permissions and the limits of connections that README.md lists, and the customers of the test.
CREATE ROLE ledger_service LOGIN CONNECTION LIMIT 6;
GRANT SELECT ON accounts, balances, ledger_transactions, ledger_entries, refused_payments TO ledger_service;
GRANT INSERT ON accounts, ledger_transactions, ledger_entries, refused_payments TO ledger_service;
GRANT UPDATE (balance) ON balances TO ledger_service;
GRANT USAGE ON SEQUENCE outside_account_number TO ledger_service;
CREATE ROLE ledger_reader LOGIN CONNECTION LIMIT 50;
GRANT SELECT ON accounts, balances, ledger_transactions, ledger_entries TO ledger_reader;

INSERT INTO accounts (id, kind) SELECT 'customer_' || number, 'CUSTOMER' FROM generate_series(1, 10000) AS number;
INSERT INTO balances (account_id, currency, starting_balance, balance)
SELECT 'customer_' || number, currency, 1000000, 1000000
FROM generate_series(1, 10000) AS number CROSS JOIN (VALUES ('USD'), ('EUR')) AS money (currency);
INSERT INTO accounts (id, kind) VALUES ('customer_full', 'CUSTOMER');
INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES ('customer_full', 'USD', 0, 0);
ALTER TABLE balances ADD CONSTRAINT refuses_a_payment CHECK (account_id <> 'customer_full' OR balance = starting_balance);

-- What the callers were told. See callers.js.
CREATE TABLE told (asked TEXT, client_id TEXT, sender TEXT, receiver TEXT, answered_at BIGINT, took BIGINT, calls INT, outcome TEXT);
-- When the test broke something, in milliseconds: just before, and when it was broken.
CREATE TABLE breaks (started_at BIGINT, broken_at BIGINT);
-- What the ledger must have for a request that is recorded.
CREATE TABLE movements_of_a_request (asked TEXT, from_account TEXT, to_account TEXT, amount NUMERIC, currency TEXT);
INSERT INTO movements_of_a_request
VALUES ('pay', 'SENDER', 'RECEIVER', 10.00, 'USD'),
       ('pay', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('pay_and_exchange', 'SENDER', 'exchange', 10.00, 'USD'),
       ('pay_and_exchange', 'exchange', 'RECEIVER', 9.00, 'EUR'),
       ('pay_and_exchange', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('send', 'SENDER', 'in_transit', 10.00, 'USD'),
       ('send', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('deliver', 'in_transit', 'bank_clearing_PARTNER', 10.00, 'USD'),
       ('return', 'in_transit', 'SENDER', 10.00, 'USD'),
       ('return', 'fee_income', 'SENDER', 0.10, 'USD');
