-- IN_PROGRESS: the ledger took the money, and a bank has to pay it. PENDING is left for a transfer whose money is not confirmed.
-- PENDING keeps DELIVER and RETURN, because the version of the apps before this one still saves them.
-- Creating a payment locks its quote first, so this does too. On a busy table it fails soon, and can run again.
SET LOCAL lock_timeout = '3s';
LOCK TABLE quotes, transfers IN ACCESS EXCLUSIVE MODE;

ALTER TABLE transfers DROP CONSTRAINT waiting_fits_the_status;
ALTER TABLE transfers ADD CONSTRAINT waiting_fits_the_status CHECK (
    waiting_for IS NULL
    OR (status = 'SCHEDULED' AND waiting_for IN ('SEND', 'DELIVER', 'RETURN'))
    OR (status = 'PENDING' AND waiting_for IN ('PAY', 'SEND', 'DELIVER', 'RETURN'))
    OR (status = 'IN_PROGRESS' AND waiting_for IN ('DELIVER', 'RETURN'))
    OR (status = 'SETTLED' AND waiting_for = 'RETURN'));

ALTER TABLE transfers DROP CONSTRAINT status_fits_the_route;
ALTER TABLE transfers ALTER COLUMN required_route
    SET EXPRESSION AS (CASE WHEN waiting_for = 'PAY' THEN 'INSIDE'
                            WHEN status = 'SCHEDULED' AND waiting_for = 'DELIVER' THEN 'INSIDE'
                            WHEN status = 'COMPLETED' THEN 'INSIDE'
                            WHEN status = 'REJECTED' AND reason_code IN ('AM04', 'AB03') THEN NULL
                            WHEN status IN ('PENDING', 'IN_PROGRESS', 'SETTLED', 'REJECTED', 'RETURNED') THEN 'BANK' END);
ALTER TABLE transfers ADD CONSTRAINT status_fits_the_route
    FOREIGN KEY (quote_id, required_route) REFERENCES quotes (id, route);
