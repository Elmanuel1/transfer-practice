INSERT INTO users (id, name, street, postcode, town, country)
VALUES ('user_1', 'Alice Martin', '12 Pine Street', '10001', 'New York', 'US'),
       ('user_2', 'Ben Okafor', '48 Lake Avenue', '60601', 'Chicago', 'US'),
       ('user_3', 'Chloe Tremblay', '7 King Street', 'M5H 1A1', 'Toronto', 'CA'),
       ('user_4', 'Dieter Braun', '3 Lindenweg', '10115', 'Berlin', 'DE');

INSERT INTO accounts (id, user_id, bank)
VALUES ('acc_1', 'user_1', 'PARTNER'),
       ('acc_2', 'user_2', 'PARTNER'),
       ('acc_3', 'user_3', 'PARTNER'),
       ('acc_4', 'user_4', 'NORTH');

INSERT INTO balances (account_id, currency, starting_balance, posted_balance)
VALUES ('acc_1', 'USD', 1000, 1000),
       ('acc_1', 'EUR', 200, 200),
       ('acc_2', 'USD', 50, 50),
       ('acc_3', 'CAD', 500, 500),
       ('acc_4', 'EUR', 200, 200);
