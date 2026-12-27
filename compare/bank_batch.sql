BEGIN;
WITH due AS (
    SELECT id FROM payments
    WHERE (next_call = 'SEND') = TRUE AND next_call_at <= CURRENT_TIMESTAMP AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
    ORDER BY next_call_at LIMIT :n @LOCK@),
claimed AS (
    UPDATE payments p SET status = 'IN_PROGRESS', sends = 1, first_sent_at = now(), last_sent_at = now(), next_call = 'FIND_STATUS',
           next_call_at = now() + interval '3 minutes', claimed_until = now() + interval '1 minute' FROM due WHERE p.id = due.id
    RETURNING p.*)
SELECT array_agg(id) AS ids, string_agg(claimed::text, '') AS rows FROM claimed \gset
COMMIT;
BEGIN;
SELECT * FROM payments WHERE id = ANY(:ids::text[]) FOR UPDATE;
SELECT * FROM cancellation_requests WHERE payment_id = ANY(:ids::text[]);
UPDATE payments SET status = 'PAID', next_call = NULL, next_call_at = NULL, claimed_until = NULL WHERE id = ANY(:ids::text[]);
COMMIT;
