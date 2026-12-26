-- The ledger is in a database of its own. Nothing reads or writes these here.
-- The drop also locks accounts and transfers, and payments wait behind it. On a busy table it fails soon, and can run again.
SET LOCAL lock_timeout = '3s';
DROP TABLE ledger_entries, ledger_transactions, balances;
