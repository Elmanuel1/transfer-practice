-- A transfer IN_PROGRESS can wait for the proxy of its bank: SEND_TO_BANK until that sent the payment, then RESULT until the bank said
-- what became of it. The bank may still stop such a payment, so the wish of the customer to cancel can be open there too.
-- Every row that is there fits. V27 checks them, with a lock that lets payments go on.
SET LOCAL lock_timeout = '3s';
ALTER TABLE transfers DROP CONSTRAINT waiting_fits_the_status;
ALTER TABLE transfers ADD CONSTRAINT waiting_fits_the_status CHECK (
    waiting_for IS NULL
    OR (status = 'SCHEDULED' AND waiting_for IN ('SEND', 'DELIVER', 'RETURN'))
    OR (status = 'PENDING' AND waiting_for IN ('PAY', 'SEND', 'DELIVER', 'RETURN'))
    OR (status = 'IN_PROGRESS' AND waiting_for IN ('SEND_TO_BANK', 'RESULT', 'DELIVER', 'RETURN'))
    OR (status = 'SETTLED' AND waiting_for = 'RETURN')) NOT VALID;

ALTER TABLE transfers DROP CONSTRAINT cancellation_fits_the_status;
ALTER TABLE transfers ADD CONSTRAINT cancellation_fits_the_status CHECK (
    cancellation IS NULL
    OR (cancellation = 'REJECTED' AND status <> 'CANCELLED')
    OR (cancellation = 'REQUESTED' AND status = 'CANCELLED')
    OR (cancellation = 'REQUESTED' AND waiting_for IS NOT NULL
        AND (waiting_for IN ('SEND', 'SEND_TO_BANK', 'RESULT')
             OR (waiting_for = 'RETURN' AND status IN ('SCHEDULED', 'IN_PROGRESS'))))) NOT VALID;
