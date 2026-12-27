INSERT INTO payments (id, amount, currency, sender_account_id, sender_name, sender_street, sender_postcode, sender_town, sender_country,
                      receiver_name, receiver_bank, receiver_account_number, message, status, next_call, next_call_at)
SELECT gen_random_uuid(), 10.5, 'USD', 'acc_' || n, 'Alice Sender', '1 Main Street', '100001', 'Lagos', 'NG',
       'Bob Receiver', 'ABCDUS33', '0123456789', 'Rent of May', 'PENDING', 'SEND', now() - (600000 - n) * interval '1 microsecond'
FROM generate_series(1, 600000) n;
VACUUM ANALYZE payments;
CREATE TABLE trial_rate (next_at TIMESTAMPTZ NOT NULL); INSERT INTO trial_rate VALUES (now());
