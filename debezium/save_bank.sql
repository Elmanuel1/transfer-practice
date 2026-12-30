-- A payment that the bank has not got yet. Debezium must not tell the names or the account number.
INSERT INTO payments (id, amount, currency, sender_account_id, sender_name, sender_street, sender_postcode, sender_town, sender_country,
    receiver_name, receiver_bank, receiver_account_number, status, next_call, next_call_at)
VALUES (:'id', 1, 'USD', 'acc_1', 'Alice', 'Street', '1', 'Lagos', 'NG', 'Bob', 'ABCDUS33', '0123456789', 'PENDING', 'SEND', now());
