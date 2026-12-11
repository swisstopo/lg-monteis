-- -----------------------------------------------------------------------------
-- Database setup for the merged MONTEIS database (MON-250), local and in tests.
--
-- Runs once as the superuser in the database the image creates from
-- POSTGRES_DB (monteis). In AWS the infrastructure sets up the same state.
-- The schema itself comes from Flyway (db/schema), run as monteis.
-- -----------------------------------------------------------------------------

-- The schemas of TimescaleDB (_timescaledb_internal and others) keep their
-- default USAGE for PUBLIC: every role needs them, revoking it breaks all queries.
-- Chunks are protected by the grants instead: core may only read sensor_reading
-- and pipeline nothing else (see V1__baseline.sql).
CREATE EXTENSION IF NOT EXISTS timescaledb;

-- Owner of the database and of schema public (owned by pg_database_owner since
-- PostgreSQL 15); runs Flyway.
CREATE ROLE monteis WITH LOGIN ENCRYPTED PASSWORD 'pwd_monteis';
ALTER DATABASE monteis OWNER TO monteis;

-- Application roles. Technical users only: what a caller may see is decided by
-- RLS from the context core sets per transaction.
CREATE ROLE core WITH LOGIN ENCRYPTED PASSWORD 'pwd_core';
CREATE ROLE pipeline WITH LOGIN ENCRYPTED PASSWORD 'pwd_pipeline';

-- No JIT for core: its queries are short, but the planner overestimates some of
-- them (LATERAL over sensor_reading) and then spends more than a second
-- compiling a query that runs in a few milliseconds (db-migration.md, A4.9).
-- Applies to every new connection of core.
ALTER ROLE core SET jit = off;

-- The schema grant and the default privileges for core are set by
-- db/schema/V1__baseline.sql, the same way in every environment.
