BEGIN;
SELECT *, CURRENT_TIMESTAMP AS now FROM payments
WHERE (next_call = 'SEND') = TRUE AND next_call_at <= CURRENT_TIMESTAMP AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
ORDER BY next_call_at LIMIT 1 @LOCK@ \gset
UPDATE payments SET status = 'IN_PROGRESS', sends = 1, first_sent_at = now(), last_sent_at = now(), next_call = 'FIND_STATUS',
       next_call_at = now() + interval '3 minutes', claimed_until = now() + interval '1 minute' WHERE id = :id;
COMMIT;
BEGIN;
SELECT *, CURRENT_TIMESTAMP AS now FROM payments WHERE id = :id FOR UPDATE;
SELECT * FROM cancellation_requests WHERE payment_id = :id;
UPDATE payments SET status = 'PAID', next_call = NULL, next_call_at = NULL, claimed_until = NULL WHERE id = :id;
COMMIT;
