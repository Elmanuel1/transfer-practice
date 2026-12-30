-- A payment that waits for the ledger.
INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, receiver_account_id, received_currency,
    payment_date, omitted_fields, fee, exchange_rate, received_amount, expires_at)
VALUES (:'id', :'id', 'acc_1', 1, 'USD', 'acc_2', 'USD', CURRENT_DATE, '', 0, 1, 1, now());
INSERT INTO transfers (id, quote_id, status, return_received, exchange_rate, received_amount, waiting_for, waiting_since)
VALUES (:'id', :'id', 'PENDING', FALSE, 1, 1, 'PAY', now() - INTERVAL '1 minute');
