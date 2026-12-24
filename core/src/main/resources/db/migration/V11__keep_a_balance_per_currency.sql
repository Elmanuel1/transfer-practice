-- An account can hold several currencies. Each has its own balance, and its own row to lock. Only customer accounts have
-- rows here: the balance of our own accounts is the sum of their entries.
ALTER TABLE accounts DROP CONSTRAINT only_customers_store_a_balance;
ALTER TABLE accounts DROP CONSTRAINT held_is_covered;

CREATE TABLE balances (
    account_id       VARCHAR(64)    NOT NULL REFERENCES accounts (id),
    currency         CHAR(3)        NOT NULL,
    starting_balance DECIMAL(19, 3) NOT NULL,
    posted_balance   DECIMAL(19, 3) NOT NULL,
    held_amount      DECIMAL(19, 3) NOT NULL DEFAULT 0,
    CONSTRAINT one_balance_per_account_and_currency PRIMARY KEY (account_id, currency),
    CONSTRAINT held_is_covered CHECK (held_amount >= 0 AND held_amount <= posted_balance)
);

INSERT INTO balances (account_id, currency, starting_balance, posted_balance, held_amount)
SELECT id, currency, starting_balance, posted_balance, held_amount FROM accounts WHERE kind = 'CUSTOMER';

ALTER TABLE accounts DROP COLUMN currency;
ALTER TABLE accounts DROP COLUMN starting_balance;
ALTER TABLE accounts DROP COLUMN posted_balance;
ALTER TABLE accounts DROP COLUMN held_amount;
