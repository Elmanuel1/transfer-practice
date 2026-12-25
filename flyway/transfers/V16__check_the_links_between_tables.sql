-- Rules that span two tables. The database works out each extra column, so no code writes it, and the foreign key on it
-- does the check.

-- A transaction resolves one of the same transfer, and of the right kind.
ALTER TABLE ledger_transactions ADD COLUMN resolved_kind VARCHAR(16)
    GENERATED ALWAYS AS (CASE WHEN kind IN ('POST', 'CANCEL') THEN 'HOLD' WHEN kind = 'REVERSE' THEN 'POST' END) ${stored};
ALTER TABLE ledger_transactions ADD CONSTRAINT one_id_transfer_and_kind UNIQUE (id, transfer_id, kind);
ALTER TABLE ledger_transactions ADD CONSTRAINT resolves_the_same_transfer
    FOREIGN KEY (resolves_id, transfer_id, resolved_kind) REFERENCES ledger_transactions (id, transfer_id, kind);

-- COMPLETED is only for money that stays inside, and what a bank reports is only for money that a bank sends. A
-- transfer that is SCHEDULED or CANCELLED can have either route.
ALTER TABLE quotes ADD COLUMN route VARCHAR(16)
    GENERATED ALWAYS AS (CASE WHEN bank IS NULL THEN 'INSIDE' ELSE 'BANK' END) ${stored};
ALTER TABLE quotes ADD CONSTRAINT one_id_and_route UNIQUE (id, route);
ALTER TABLE transfers ADD COLUMN required_route VARCHAR(16)
    GENERATED ALWAYS AS (CASE WHEN status = 'COMPLETED' THEN 'INSIDE'
                              WHEN status IN ('PENDING', 'SETTLED', 'REJECTED', 'RETURNED') THEN 'BANK' END) ${stored};
ALTER TABLE transfers ADD CONSTRAINT status_fits_the_route
    FOREIGN KEY (quote_id, required_route) REFERENCES quotes (id, route);

-- Only a customer has a stored balance.
ALTER TABLE accounts ADD CONSTRAINT one_id_and_kind UNIQUE (id, kind);
ALTER TABLE balances ADD COLUMN account_kind VARCHAR(16) GENERATED ALWAYS AS ('CUSTOMER') ${stored};
ALTER TABLE balances ADD CONSTRAINT only_customers_store_a_balance
    FOREIGN KEY (account_id, account_kind) REFERENCES accounts (id, kind);
