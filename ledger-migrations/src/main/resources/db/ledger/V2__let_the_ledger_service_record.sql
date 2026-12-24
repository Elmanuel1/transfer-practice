-- The ledger service records money, and changes nothing that is recorded. Of a balance it changes only the amount.
GRANT SELECT ON accounts, balances, ledger_transactions, ledger_entries, refused_payments TO ledger_service;
GRANT INSERT ON accounts, ledger_transactions, ledger_entries, refused_payments TO ledger_service;
GRANT UPDATE (balance) ON balances TO ledger_service;
GRANT USAGE ON SEQUENCE outside_account_number TO ledger_service;
