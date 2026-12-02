-- Teacher feedback (2026-11-28): the user Vinod is shown as "Vinod Kumar". Run once on an EXISTING database
-- (a fresh database already gets it from data.sql). Id, login and password are unchanged.
USE icc_assignment;

UPDATE app_user SET full_name = 'Vinod Kumar' WHERE id = 5 AND email = 'vinod@icc.com';

SELECT id, username, full_name, role, team_id FROM app_user WHERE id = 5;
