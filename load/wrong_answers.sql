-- Each row is a problem: a caller without the answer that it must get, or an answer that the ledger does not have once.
SELECT 'no good answer: ' || outcome AS problem, asked, client_id FROM told WHERE outcome NOT IN ('OUTCOME_RECORDED', 'FOUND')
UNION ALL
SELECT 'recorded ' || count(movement.id) || ' times', told.asked, told.client_id
FROM told
LEFT JOIN ledger_transactions movement
  ON movement.product = 'TRANSFER'
 AND movement.client_id = told.client_id
 AND CASE told.asked
         WHEN 'pay' THEN movement.from_account_id LIKE 'customer\_%' AND movement.to_account_id <> 'fee_income'
         WHEN 'send' THEN movement.to_account_id = 'in_transit'
         WHEN 'deliver' THEN movement.from_account_id = 'in_transit' AND movement.to_account_id = 'bank_clearing_PARTNER'
         WHEN 'return' THEN movement.from_account_id = 'in_transit' AND movement.to_account_id LIKE 'customer\_%'
     END
WHERE told.outcome = 'OUTCOME_RECORDED'
GROUP BY told.asked, told.client_id
HAVING count(movement.id) <> 1;
