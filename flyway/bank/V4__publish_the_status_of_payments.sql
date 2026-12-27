-- Debezium reads this and tells the transfer side which payment changed. Names and account numbers are not in it.
CREATE PUBLICATION payment_status FOR TABLE payments (id, status) WITH (publish = 'insert, update');
