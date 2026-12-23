-- Bank fees and currency exchange have accounts of their own. Like bank clearing, they store no balance.
ALTER TABLE accounts ADD COLUMN account_kind VARCHAR(16) NOT NULL DEFAULT 'CUSTOMER';
UPDATE accounts SET account_kind = kind;
ALTER TABLE accounts DROP CONSTRAINT only_customers_store_a_balance;
ALTER TABLE accounts DROP COLUMN kind;
ALTER TABLE accounts RENAME COLUMN account_kind TO kind;
ALTER TABLE accounts ADD CONSTRAINT known_account_kind
    CHECK (kind IN ('CUSTOMER', 'BANK_CLEARING', 'FEE_INCOME', 'EXCHANGE'));
ALTER TABLE accounts ADD CONSTRAINT only_customers_store_a_balance
    CHECK ((kind = 'CUSTOMER') = (posted_balance IS NOT NULL));

-- The bank that sends the account's money to people outside.
ALTER TABLE accounts ADD COLUMN bank VARCHAR(32);
UPDATE accounts SET bank = 'PARTNER' WHERE kind = 'CUSTOMER';
ALTER TABLE accounts ADD CONSTRAINT only_customers_have_a_bank CHECK ((kind = 'CUSTOMER') = (bank IS NOT NULL));

INSERT INTO accounts (id, kind, currency, starting_balance)
VALUES ('bank_clearing_EUR', 'BANK_CLEARING', 'EUR', 0),
       ('fee_income_USD', 'FEE_INCOME', 'USD', 0),
       ('fee_income_CAD', 'FEE_INCOME', 'CAD', 0),
       ('fee_income_EUR', 'FEE_INCOME', 'EUR', 0),
       ('exchange_USD', 'EXCHANGE', 'USD', 0),
       ('exchange_CAD', 'EXCHANGE', 'CAD', 0),
       ('exchange_EUR', 'EXCHANGE', 'EUR', 0);

-- Each bank makes its own event ids, so two banks can use the same one.
ALTER TABLE bank_events ADD COLUMN bank VARCHAR(32) NOT NULL DEFAULT 'PARTNER';
ALTER TABLE bank_events ALTER COLUMN bank DROP DEFAULT;
ALTER TABLE bank_events DROP CONSTRAINT one_event_per_id;
ALTER TABLE bank_events ADD CONSTRAINT one_event_per_bank_and_id PRIMARY KEY (bank, event_id);
