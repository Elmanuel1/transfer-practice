-- The receiver is one of our accounts, or someone outside with a name. The two have a column each, so the database can
-- check that the account exists.
ALTER TABLE quotes ADD COLUMN receiver_account_id VARCHAR(64) REFERENCES accounts (id);
ALTER TABLE quotes ADD COLUMN receiver_name VARCHAR(255);
UPDATE quotes SET receiver_account_id = counterparty WHERE bank IS NULL;
UPDATE quotes SET receiver_name = counterparty WHERE bank IS NOT NULL;
ALTER TABLE quotes DROP COLUMN counterparty;
ALTER TABLE quotes RENAME COLUMN counterparty_account_number TO receiver_account_number;
ALTER TABLE quotes RENAME COLUMN counterparty_bank TO receiver_bank;

-- The account number and bank are not required: a quote from before V8 has none.
ALTER TABLE quotes ADD CONSTRAINT receiver_fits_the_route CHECK (
    CASE WHEN bank IS NULL
         THEN receiver_account_id IS NOT NULL AND receiver_name IS NULL
              AND receiver_account_number IS NULL AND receiver_bank IS NULL
         ELSE receiver_account_id IS NULL AND receiver_name IS NOT NULL END);
