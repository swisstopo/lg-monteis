-- -----------------------------------------------------------------------------
-- Database setup for the merged MONTEIS database (MON-250), local and in tests.
--
-- Runs once as the superuser in the database the image creates from
-- POSTGRES_DB (monteis). In AWS the infrastructure sets up the same state.
-- The schema itself comes from Flyway (db/schema), run as monteis_ts.
-- -----------------------------------------------------------------------------

-- The schemas of TimescaleDB (_timescaledb_internal and others) keep their
-- default USAGE for PUBLIC: every role needs them, revoking it breaks all queries.
-- Chunks are protected by the grants instead: core has none on sensor_reading
-- (see V1__baseline.sql).
CREATE EXTENSION IF NOT EXISTS timescaledb;

-- Owner of the database and of schema public (owned by pg_database_owner since
-- PostgreSQL 15); runs Flyway.
CREATE ROLE monteis_ts WITH LOGIN ENCRYPTED PASSWORD 'pwd_monteis_ts';
ALTER DATABASE monteis OWNER TO monteis_ts;

-- Application roles. Technical users only: what a caller may see is decided by
-- RLS from the context core sets per transaction.
CREATE ROLE core WITH LOGIN ENCRYPTED PASSWORD 'pwd_core';
CREATE ROLE pipeline WITH LOGIN ENCRYPTED PASSWORD 'pwd_pipeline';

-- No JIT for core: its queries are short, but the planner overestimates some of
-- them (LATERAL over sensor_reading_secured) and then spends more than a second
-- compiling a query that runs in a few milliseconds (db-migration.md, A4.9).
-- Applies to every new connection of core.
ALTER ROLE core SET jit = off;

GRANT USAGE ON SCHEMA public TO core, pipeline;

-- core reads and writes every table monteis_ts creates; V1__baseline.sql takes
-- sensor_reading away from core again and grants only the view
-- sensor_reading_secured. pipeline gets no default privileges, only the explicit
-- grants on sensor_reading from the baseline.
ALTER DEFAULT PRIVILEGES FOR ROLE monteis_ts IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO core;
ALTER DEFAULT PRIVILEGES FOR ROLE monteis_ts IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO core;
