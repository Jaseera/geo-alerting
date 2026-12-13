-- One-time setup of a local development database. Run as a PostgreSQL superuser, passing the
-- application password on the command line so it is never stored in the repository:
--
--   psql -h localhost -p 5432 -U postgres -v app_password='choose-one' -f backend/db/local-setup.sql
--
-- Then put the same password in backend/.env (DB_PASSWORD). Tables are created by the Flyway
-- migrations in src/main/resources/db/migration, not here.

SELECT format('CREATE ROLE geofence LOGIN PASSWORD %L', :'app_password')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'geofence')
\gexec

SELECT 'CREATE DATABASE geofence OWNER geofence ENCODING ''UTF8'''
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'geofence')
\gexec

\connect geofence
ALTER SCHEMA public OWNER TO geofence;
