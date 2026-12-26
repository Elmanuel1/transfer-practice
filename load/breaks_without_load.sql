-- Each row is a break that proves nothing: no payment was recorded in the 2 seconds before it, or none that was asked for
-- after it.
SELECT breaks.broken_at
FROM breaks
LEFT JOIN told ON told.outcome = 'OUTCOME_RECORDED'
GROUP BY breaks.started_at, breaks.broken_at
HAVING count(*) FILTER (WHERE told.answered_at BETWEEN breaks.started_at - 2000 AND breaks.started_at) = 0
    OR count(*) FILTER (WHERE told.answered_at - told.took > breaks.broken_at) = 0;
