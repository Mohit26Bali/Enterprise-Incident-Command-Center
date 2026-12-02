-- D42 (2026-11-28): incident priority follows ServiceNow's table: impact 3 with urgency 3 is priority 4, not 5.
-- Run once on an EXISTING database. Only the incidents with impact 3 and urgency 3 change.
USE icc_incident;

UPDATE incident SET priority = 4 WHERE impact = 3 AND urgency = 3 AND priority = 5;

SELECT priority, COUNT(*) AS incidents FROM incident GROUP BY priority ORDER BY priority;
