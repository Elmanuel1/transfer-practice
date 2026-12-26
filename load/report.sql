-- An answer needed more calls when the first one failed, or had no answer within 2 seconds.
-- One line for the payments, and one for the reads. The longest pause is the time in which no caller had an answer.
WITH answers AS (
    SELECT CASE asked WHEN 'read' THEN 'reads' ELSE 'payments' END AS what, answered_at, took, calls,
           answered_at - lag(answered_at) OVER (PARTITION BY asked = 'read' ORDER BY answered_at) AS pause
    FROM told
)
SELECT format('| %s | %s | %s | %s | %s | %s%% | %s%% | %s | %s |', :'name', what, count(*),
              round(count(*) * 1000.0 / greatest(max(answered_at) - min(answered_at), 1)),
              percentile_disc(0.95) WITHIN GROUP (ORDER BY took),
              round(100.0 * count(*) FILTER (WHERE took > 200) / count(*), 2),
              round(100.0 * count(*) FILTER (WHERE calls > 1) / count(*), 2), max(took), max(pause))
FROM answers GROUP BY what ORDER BY what;
