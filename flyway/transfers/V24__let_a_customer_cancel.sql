-- What became of the wish of the customer to cancel. Empty when there was none.
-- REQUESTED stays only where it still leads to CANCELLED. So a version of the apps that does not know the wish cannot
-- save a next step that forgets it: its change fails, and is tried again.
SET LOCAL lock_timeout = '3s';
ALTER TABLE transfers ADD COLUMN cancellation VARCHAR(16);
ALTER TABLE transfers ADD CONSTRAINT cancellation_fits_the_status CHECK (
    cancellation IS NULL
    OR (cancellation = 'REJECTED' AND status <> 'CANCELLED')
    OR (cancellation = 'REQUESTED' AND status = 'CANCELLED')
    OR (cancellation = 'REQUESTED' AND waiting_for IS NOT NULL
        AND (waiting_for = 'SEND' OR (waiting_for = 'RETURN' AND status IN ('SCHEDULED', 'IN_PROGRESS')))));
