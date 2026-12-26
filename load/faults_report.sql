SELECT format('| %s | %s | %s | %s | %s | %s | %s%% | %s |', :'fault', count(*),
              percentile_disc(0.95) WITHIN GROUP (ORDER BY took) FILTER (WHERE asked_at < :started),
              percentile_disc(0.95) WITHIN GROUP (ORDER BY took) FILTER (WHERE asked_at BETWEEN :broken AND :repaired),
              percentile_disc(0.95) WITHIN GROUP (ORDER BY took) FILTER (WHERE asked_at > :repaired),
              max(took), round(100.0 * count(*) FILTER (WHERE asked_again > 0) / count(*), 1),
              round((:recovered - :repaired) / 1000.0))
FROM (SELECT asked_at, answered_at - asked_at AS took, asked_again FROM told) AS answers;
