INSERT INTO accounts (id, bank, holder_name, holder_street, holder_postcode, holder_town, holder_country)
VALUES ('acc_1', 'PARTNER', 'Alice Martin', '12 Pine Street', '10001', 'New York', 'US'),
       ('acc_2', 'PARTNER', 'Ben Okafor', '48 Lake Avenue', '60601', 'Chicago', 'US'),
       ('acc_3', 'PARTNER', 'Chloe Tremblay', '7 King Street', 'M5H 1A1', 'Toronto', 'CA'),
       ('acc_4', 'NORTH', 'Dieter Braun', '3 Lindenweg', '10115', 'Berlin', 'DE');

INSERT INTO balances (account_id, currency, starting_balance, posted_balance)
VALUES ('acc_1', 'USD', 1000, 1000),
       ('acc_1', 'EUR', 200, 200),
       ('acc_2', 'USD', 50, 50),
       ('acc_3', 'CAD', 500, 500),
       ('acc_4', 'EUR', 200, 200);
