-- Each row is a problem: a transfer without its right end, money that the ledger moved for it and should not have, or the other way
-- round, and a customer who was told something else. With too_late, a payment that was confirmed too late may be rejected.
-- With old_version, a customer may be told PENDING, as the version before IN_PROGRESS does.
WITH transfer AS (
    SELECT transfers.id, quote_id, transfers.status, transfers.reason_code, transfers.waiting_for, quotes.message AS kind,
           quotes.account_id AS sender, quotes.receiver_account_id AS receiver,
           :too_late AND transfers.status = 'REJECTED' AND transfers.reason_code IS NOT DISTINCT FROM 'AB03' AS rejected_too_late
    FROM transfers
    JOIN quotes ON quotes.id = transfers.quote_id
), expected AS (
    SELECT transfer.id AS client_id,
           CASE from_account WHEN 'SENDER' THEN sender ELSE from_account END AS from_account_id,
           CASE to_account WHEN 'SENDER' THEN sender WHEN 'RECEIVER' THEN receiver ELSE to_account END AS to_account_id,
           amount, currency
    FROM transfer
    -- When it was rejected too late, all of its money came back, or none was taken.
    JOIN movements ON movements.kind = CASE WHEN rejected_too_late THEN 'rejected' ELSE transfer.kind END
    WHERE NOT rejected_too_late OR EXISTS (SELECT FROM in_ledger WHERE client_id = transfer.id)
)
SELECT 'wrong end' AS problem, kind, transfer.id, transfer.status, transfer.reason_code
FROM transfer
JOIN ends USING (kind)
WHERE waiting_for IS NOT NULL
   OR (NOT rejected_too_late AND (transfer.status, transfer.reason_code) IS DISTINCT FROM (ends.status, ends.reason_code))
UNION ALL
SELECT 'not in the ledger', NULL, client_id, to_account_id, amount::TEXT
FROM (SELECT * FROM expected EXCEPT ALL SELECT * FROM in_ledger) AS missing
UNION ALL
SELECT 'should not be in the ledger', NULL, client_id, to_account_id, amount::TEXT
FROM (SELECT * FROM in_ledger EXCEPT ALL SELECT * FROM expected) AS extra
UNION ALL
-- A transfer that was still in progress can end in any way. A settled one can come back. What the customer asked for is in the
-- line of the customer, and the quote must say the same.
SELECT 'the customer was told something else', told.kind, told.quote_id, told.status, transfer.status
FROM told
LEFT JOIN transfer USING (quote_id)
LEFT JOIN quotes ON quotes.id = told.quote_id
WHERE (CASE told.status
           WHEN 'EXPIRED' THEN transfer.id IS NULL AND quotes.expires_at <= to_timestamp(told.answered_at / 1000.0)
           WHEN 'TOO_EXPENSIVE' THEN transfer.reason_code = 'AM04'
           ELSE told.transfer_id = transfer.id
                AND (told.status IN ('IN_PROGRESS', transfer.status) OR (told.status, transfer.status) = ('SETTLED', 'RETURNED')
                     OR (told.status = 'SCHEDULED' AND starts_with(told.kind, 'later_')) OR (:old_version AND told.status = 'PENDING'))
       END) IS NOT TRUE
   OR told.kind IS DISTINCT FROM quotes.message
UNION ALL
SELECT 'nobody was told of it', kind, transfer.id, transfer.status, NULL
FROM transfer
WHERE NOT EXISTS (SELECT FROM told WHERE told.quote_id = transfer.quote_id);
