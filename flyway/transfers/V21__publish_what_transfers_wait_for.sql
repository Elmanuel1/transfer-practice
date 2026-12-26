-- Debezium reads the changes that this publishes. A message says which transfer to look at, so it needs no other column.
-- PostgreSQL can only leave out the rows that wait for nothing when waiting_for is part of the key. So they are published too.
CREATE PUBLICATION waiting_transfers FOR TABLE transfers (id, waiting_for) WITH (publish = 'insert, update');
