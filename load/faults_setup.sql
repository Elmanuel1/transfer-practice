-- The user of Debezium, the customers of the test, and what must become of their transfers.
CREATE ROLE debezium LOGIN REPLICATION;
GRANT SELECT (id, waiting_for) ON transfers TO debezium;

INSERT INTO users (id, name, street, postcode, town, country)
SELECT 'user_' || number, 'Customer ' || number, '1 Main Street', '10001', 'New York', 'US' FROM generate_series(1, 10000) AS number;
INSERT INTO accounts (id, user_id, bank) SELECT 'customer_' || number, 'user_' || number, 'PARTNER' FROM generate_series(1, 10000) AS number;

-- What the customers were told. See customers.js.
CREATE TABLE told (kind TEXT, quote_id TEXT, transfer_id TEXT, status TEXT, asked_at BIGINT, answered_at BIGINT, asked_again INT);
-- A copy of what the ledger has, which is in another database.
CREATE TABLE in_ledger (client_id TEXT, from_account_id TEXT, to_account_id TEXT, amount NUMERIC, currency TEXT);
-- The ends that each kind of transfer can have, and what the ledger must have for it then. One that is CANCELLED has the money of 'rejected'.
CREATE TABLE ends (kind TEXT, status TEXT, reason_code TEXT);
INSERT INTO ends
VALUES ('inside', 'COMPLETED', NULL),
       ('exchange', 'COMPLETED', NULL),
       ('settled', 'SETTLED', NULL),
       ('rejected', 'REJECTED', 'AC01'),
       ('returned', 'RETURNED', 'AC04'),
       -- The customer cancels. It can be too late.
       ('cancelled', 'CANCELLED', NULL),
       ('cancelled', 'SETTLED', NULL),
       ('too_expensive', 'REJECTED', 'AM04'),
       ('later_inside', 'COMPLETED', NULL),
       ('later_settled', 'SETTLED', NULL);
CREATE TABLE movements (kind TEXT, from_account TEXT, to_account TEXT, amount NUMERIC, currency TEXT);
INSERT INTO movements
VALUES ('inside', 'SENDER', 'RECEIVER', 10.00, 'USD'),
       ('inside', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('exchange', 'SENDER', 'exchange', 10.00, 'USD'),
       ('exchange', 'exchange', 'RECEIVER', 9.20, 'EUR'),
       ('exchange', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('settled', 'SENDER', 'in_transit', 10.00, 'USD'),
       ('settled', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('settled', 'in_transit', 'bank_clearing_PARTNER', 10.00, 'USD'),
       ('rejected', 'SENDER', 'in_transit', 10.00, 'USD'),
       ('rejected', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('rejected', 'in_transit', 'SENDER', 10.00, 'USD'),
       ('rejected', 'fee_income', 'SENDER', 0.10, 'USD'),
       ('cancelled', 'SENDER', 'in_transit', 10.00, 'USD'),
       ('cancelled', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('cancelled', 'in_transit', 'bank_clearing_PARTNER', 10.00, 'USD'),
       ('returned', 'SENDER', 'in_transit', 10.00, 'USD'),
       ('returned', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('returned', 'in_transit', 'bank_clearing_PARTNER', 10.00, 'USD'),
       ('returned', 'bank_clearing_PARTNER', 'SENDER', 10.00, 'USD'),
       ('later_inside', 'SENDER', 'in_transit', 10.00, 'USD'),
       ('later_inside', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('later_inside', 'in_transit', 'RECEIVER', 10.00, 'USD'),
       ('later_settled', 'SENDER', 'in_transit', 10.00, 'USD'),
       ('later_settled', 'SENDER', 'fee_income', 0.10, 'USD'),
       ('later_settled', 'in_transit', 'bank_clearing_PARTNER', 10.00, 'USD');

-- What the apps sent to the collector. See samples.jq.
CREATE TABLE samples (at BIGINT, app TEXT, instance TEXT, name TEXT, tags JSONB, value DOUBLE PRECISION);
