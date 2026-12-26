-- Each row is a problem: a transaction whose two sides are not right, a balance that is not what its entries say, or a
-- payment that used money of another one.
SELECT 'sides of a transaction' AS problem, movement.id::TEXT AS id
FROM ledger_transactions movement
LEFT JOIN ledger_entries entry ON entry.ledger_transaction_id = movement.id
GROUP BY movement.id
HAVING count(entry.id) <> 2
    OR count(entry.id) FILTER (WHERE entry.currency = movement.currency AND (entry.account_id, entry.amount)
                               IN ((movement.from_account_id, -movement.amount), (movement.to_account_id, movement.amount))) <> 2
UNION ALL
SELECT 'balance of a customer', balance.account_id
FROM balances balance
LEFT JOIN ledger_entries entry ON entry.account_id = balance.account_id AND entry.currency = balance.currency
GROUP BY balance.account_id, balance.currency
HAVING balance.balance <> balance.starting_balance + COALESCE(SUM(entry.amount), 0)
UNION ALL
SELECT 'money of another payment', movement.client_id
FROM ledger_entries entry
JOIN ledger_transactions movement ON movement.id = entry.ledger_transaction_id
WHERE entry.account_id = 'in_transit' OR entry.account_id LIKE 'bank_clearing%'
GROUP BY movement.product, movement.client_id, entry.account_id, entry.currency
HAVING SUM(entry.amount) < 0;
