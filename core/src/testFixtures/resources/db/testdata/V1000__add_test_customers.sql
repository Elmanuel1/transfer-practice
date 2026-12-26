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
