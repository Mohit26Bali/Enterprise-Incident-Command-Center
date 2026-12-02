-- D44, step D5: a problem may live in ServiceNow, so ICC's corrective actions and incident links refer to it by its key only
-- (problem_ref.id). Run once on the RCA schema, before switching ICC_PROBLEM_STORE to servicenow:
--   mysql -u icc -p icc_rca < scripts/migrate-drop-problem-fks.sql
-- (it fails with "Can't DROP" if a key is already gone: that is fine, run the other line alone)
ALTER TABLE corrective_action DROP FOREIGN KEY fk_action_problem;
ALTER TABLE problem_incident DROP FOREIGN KEY fk_problem_incident_problem;
