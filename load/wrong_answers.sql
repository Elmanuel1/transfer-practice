-- Each row is a problem: a caller without the answer that it must get, or a payment that was recorded for a caller and is
-- not in the ledger exactly as asked: each movement once, and no other.
WITH expected AS (
    SELECT told.asked, told.client_id, movement.amount, movement.currency,
           CASE movement.from_account WHEN 'SENDER' THEN told.sender ELSE movement.from_account END AS from_account_id,
           CASE movement.to_account WHEN 'SENDER' THEN told.sender WHEN 'RECEIVER' THEN told.receiver ELSE movement.to_account END AS to_account_id
    FROM told
    JOIN movements_of_a_request movement ON movement.asked = told.asked
    WHERE told.outcome = 'OUTCOME_RECORDED'
), payments AS (
    SELECT client_id, count(*) AS movements FROM expected GROUP BY client_id
)
SELECT 'no good answer: ' || outcome AS problem, asked, client_id FROM told WHERE outcome NOT IN ('OUTCOME_RECORDED', 'FOUND')
UNION ALL
SELECT 'not recorded as asked', expected.asked, expected.client_id
FROM expected
LEFT JOIN ledger_transactions recorded
  ON recorded.product = 'TRANSFER'
 AND recorded.client_id = expected.client_id
 AND recorded.from_account_id = expected.from_account_id
 AND recorded.to_account_id = expected.to_account_id
 AND recorded.amount = expected.amount
 AND recorded.currency = expected.currency
WHERE recorded.id IS NULL
UNION ALL
SELECT 'more or less than asked', 'payment', payments.client_id
FROM payments
LEFT JOIN ledger_transactions recorded ON recorded.product = 'TRANSFER' AND recorded.client_id = payments.client_id
GROUP BY payments.client_id, payments.movements
HAVING count(recorded.id) <> payments.movements;
