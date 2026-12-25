-- One clearing account per bank and currency, so each can be matched to the statement of that bank. The money of a
-- scheduled transfer inside waits in transit: no bank has a part in it.
ALTER TABLE accounts DROP CONSTRAINT known_account_kind;
ALTER TABLE accounts ADD CONSTRAINT known_account_kind
    CHECK (kind IN ('CUSTOMER', 'BANK_CLEARING', 'IN_TRANSIT', 'FEE_INCOME', 'EXCHANGE'));
ALTER TABLE accounts DROP CONSTRAINT only_customers_have_a_bank;

-- Each account of our own is in one currency. A customer has a balance per currency instead.
ALTER TABLE accounts ADD COLUMN currency CHAR(3);
UPDATE accounts SET currency = RIGHT(id, 3) WHERE kind <> 'CUSTOMER';

INSERT INTO accounts (id, kind, bank, currency)
SELECT 'bank_clearing_' || banks.name || '_' || a.currency, 'BANK_CLEARING', banks.name, a.currency
FROM accounts a
CROSS JOIN (VALUES ('PARTNER'), ('NORTH')) AS banks (name)
WHERE a.kind = 'BANK_CLEARING';

INSERT INTO accounts (id, kind, currency)
SELECT 'in_transit_' || currency, 'IN_TRANSIT', currency FROM accounts WHERE kind = 'BANK_CLEARING' AND bank IS NULL;

-- The amounts stay as they are. Only the account that stands for the other side gets a more exact name.
UPDATE ledger_entries
SET account_id = (
    SELECT CASE WHEN q.bank IS NULL THEN 'in_transit_' ELSE 'bank_clearing_' || q.bank || '_' END || ledger_entries.currency
    FROM ledger_transactions l
    JOIN transfers t ON t.id = l.transfer_id
    JOIN quotes q ON q.id = t.quote_id
    WHERE l.id = ledger_entries.ledger_transaction_id)
WHERE account_id IN (SELECT id FROM accounts WHERE kind = 'BANK_CLEARING' AND bank IS NULL);

DELETE FROM accounts WHERE kind = 'BANK_CLEARING' AND bank IS NULL;

ALTER TABLE accounts ADD CONSTRAINT bank_fits_the_kind
    CHECK ((kind IN ('CUSTOMER', 'BANK_CLEARING')) = (bank IS NOT NULL));
ALTER TABLE accounts ADD CONSTRAINT only_our_own_accounts_have_a_currency
    CHECK ((kind = 'CUSTOMER') = (currency IS NULL));
