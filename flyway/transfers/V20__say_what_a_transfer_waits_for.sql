-- Creating a payment locks its quote first, so this does too. A read that joins both takes them the other way round, in one
-- statement. In the rare case that the two meet, PostgreSQL stops one of them, and it can be tried again.
LOCK TABLE quotes, transfers IN ACCESS EXCLUSIVE MODE;

-- The request to the ledger that has no answer yet, and since when. Both are empty when a transfer waits for nothing.
ALTER TABLE transfers ADD COLUMN waiting_for VARCHAR(16);
ALTER TABLE transfers ADD COLUMN waiting_since TIMESTAMP WITH TIME ZONE;
ALTER TABLE transfers ADD CONSTRAINT waiting_has_a_time CHECK ((waiting_for IS NULL) = (waiting_since IS NULL));
ALTER TABLE transfers ADD CONSTRAINT waiting_fits_the_status CHECK (
    waiting_for IS NULL
    OR (status = 'SCHEDULED' AND waiting_for IN ('SEND', 'DELIVER', 'RETURN'))
    OR (status = 'PENDING' AND waiting_for IN ('PAY', 'SEND', 'DELIVER', 'RETURN'))
    OR (status = 'SETTLED' AND waiting_for = 'RETURN'));
-- The bank sent the money back before it settled. Without the RETURN, nothing would give it to the sender.
ALTER TABLE transfers ADD CONSTRAINT an_early_return_is_not_forgotten
    CHECK (status <> 'SETTLED' OR NOT return_received OR waiting_for IS NOT NULL);
CREATE INDEX waiting_transfers ON transfers (waiting_since) WHERE waiting_for IS NOT NULL;

-- What a transfer waits for says its route too. A SCHEDULED one that waits for SEND or RETURN can have either.
-- We refuse a payment ourselves with AM04, too little money, or AB03, closed. That can have either route as well.
ALTER TABLE transfers DROP CONSTRAINT status_fits_the_route;
ALTER TABLE transfers DROP COLUMN required_route;
ALTER TABLE transfers ADD COLUMN required_route VARCHAR(16)
    GENERATED ALWAYS AS (CASE WHEN waiting_for = 'PAY' THEN 'INSIDE'
                              WHEN status = 'SCHEDULED' AND waiting_for = 'DELIVER' THEN 'INSIDE'
                              WHEN status = 'COMPLETED' THEN 'INSIDE'
                              WHEN status = 'REJECTED' AND reason_code IN ('AM04', 'AB03') THEN NULL
                              WHEN status IN ('PENDING', 'SETTLED', 'REJECTED', 'RETURNED') THEN 'BANK' END) STORED;
ALTER TABLE transfers ADD CONSTRAINT status_fits_the_route
    FOREIGN KEY (quote_id, required_route) REFERENCES quotes (id, route);

-- The reason of a bank is saved with the RETURN that follows from it. A scheduled transfer was not at a bank yet.
-- With =, an empty waiting_for would make the check unknown, and an unknown check passes.
ALTER TABLE transfers DROP CONSTRAINT only_a_failure_has_a_reason;
ALTER TABLE transfers ADD CONSTRAINT only_a_failure_has_a_reason
    CHECK (reason_code IS NULL OR status = 'REJECTED' OR return_received
           OR (status <> 'SCHEDULED' AND waiting_for IS NOT DISTINCT FROM 'RETURN'));
