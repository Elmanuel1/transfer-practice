\set base random(1, 1000000000000000)
BEGIN;
@TAKE@
SELECT t.* FROM generate_series(1, :n::int) i JOIN ledger_transactions t ON t.product = 'TRANSFER' AND t.client_id = :base::text || '-' || i;
SELECT r.* FROM generate_series(1, :n::int) i JOIN refused_payments r ON r.product = 'TRANSFER' AND r.client_id = :base::text || '-' || i;
WITH wanted AS (
    SELECT :base::text || '-' || i AS client_id, 'acc_' || (1 + abs(hashint8(:base::bigint + i)::bigint) % :customers::int) AS sender,
           side.to_id, side.amount, side.bank
    FROM generate_series(1, :n::int) i CROSS JOIN (VALUES ('in_transit', 10.00, 'PARTNER'), ('fee_income', 0.10, NULL)) side (to_id, amount, bank)),
saved AS (
    INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency, receiver_currency, paying_bank)
    SELECT 'TRANSFER', client_id, sender, to_id, amount, 'USD', 'USD', bank FROM wanted
    RETURNING id, from_account_id, to_account_id, amount)
INSERT INTO ledger_entries (ledger_transaction_id, account_id, other_account_id, description, amount, currency)
SELECT saved.id, side.account_id, side.other_id, 'Transfer', side.amount, 'USD'
FROM saved CROSS JOIN LATERAL (VALUES (from_account_id, 'outside_1', -amount), (to_account_id, from_account_id, amount)) side (account_id, other_id, amount);
@ORDER@
UPDATE balances b SET balance = b.balance - w.total
FROM (SELECT 'acc_' || (1 + abs(hashint8(:base::bigint + i)::bigint) % :customers::int) AS account_id, 10.10 * count(*) AS total
      FROM generate_series(1, :n::int) i GROUP BY 1) w
WHERE b.account_id = w.account_id AND b.currency = 'USD' AND b.balance >= w.total;
COMMIT;
