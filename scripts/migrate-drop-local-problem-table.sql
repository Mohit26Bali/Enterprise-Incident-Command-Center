-- D9 (D44): the problems live in ServiceNow, and ICC no longer has a local problem table. Run ONCE, after the four demo problems have been
-- migrated (scripts/migrate-problems-to-servicenow.mjs) and the foreign keys were dropped (scripts/migrate-drop-problem-fks.sql).
-- Keep a copy first:
--   mysqldump -u icc -p icc_rca problem > problem-table-backup.sql        (run it from cmd or bash, not PowerShell, for the redirect)
-- Then, in the mysql client (or: mysql -u icc -p icc_rca -e "source scripts/migrate-drop-local-problem-table.sql"):
DROP TABLE IF EXISTS problem;
