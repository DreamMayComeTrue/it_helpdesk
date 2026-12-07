-- FixDesk: one-time database setup.
--
-- Run this once as the MySQL root user (MySQL Workbench, or the mysql client).
-- It creates an empty database named "fixdesk" and a login the application uses.
-- It does NOT create the tables: FixDesk does that itself on its first start,
-- from src/main/resources/schema.sql, and then loads the demo rows from data.sql.
--
-- Before running: replace CHANGE_ME below with a password of your own.
-- Do not save or commit this file with your real password in it.
-- Give the same password to the application through the DB_PASSWORD environment variable.
--
-- Safe to run again: nothing is dropped, and the password is simply set again.

CREATE DATABASE IF NOT EXISTS fixdesk
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

CREATE USER IF NOT EXISTS 'fixdesk'@'localhost' IDENTIFIED BY 'CHANGE_ME';
ALTER USER 'fixdesk'@'localhost' IDENTIFIED BY 'CHANGE_ME';

-- The application only needs its own database, nothing else on the server.
GRANT ALL PRIVILEGES ON fixdesk.* TO 'fixdesk'@'localhost';

-- Check: both queries should return one row.
SELECT schema_name, default_character_set_name
  FROM information_schema.schemata
 WHERE schema_name = 'fixdesk';

SELECT user, host
  FROM mysql.user
 WHERE user = 'fixdesk';
