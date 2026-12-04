# Database Architecture & Security Setup

The application uses **one** PostgreSQL database with TimescaleDB, called `monteis`, with a single schema `public`. It holds the metadata tables and the hypertable `sensor_reading`. We enforce strict security by separating the Data Definition Language (DDL) role from the Data Manipulation Language (DML) roles, and by letting the database decide which rows a caller may read.

Every environment starts with an empty database: only the schema is migrated, no data is carried over.

---

## Directory Structure

* **`db/schema`**: the Flyway migrations, starting with `V1__baseline.sql`. This is the only location that runs in AWS.
* **`db/seed`**: `R__seed_dev_data.sql`, a repeatable migration with development data. It runs **only locally and in Testcontainers**, never in AWS: the migration image does not contain it, and its `TRUNCATE … CASCADE` would delete real data.
* **`db/archive`**: the migrations of the former two databases (`meta`, `timescale`), kept for reference. No Flyway location points here.
* **`db/perf`**: scripts for performance measurements on generated data, local only (see `db/perf/README.md`). No Flyway location points here.

---

## Centralized Configuration (Environment Variables)

### Database Identification

* **DB_NAME**: name of the database, `monteis` in every environment.

### Migration Role (DDL)

* **DB_FLYWAY_USER** & **DB_FLYWAY_PWD**: role `monteis_ts`. It owns the database and therefore the schema `public`, and it owns every object Flyway creates.
* **Why:** Only this role executes Flyway migrations. Separating it from the application roles ensures runtime applications cannot alter the database structure.

### Application Roles (DML)

* **CORE_DB_USER** & **CORE_DB_PWD**: role `core`, the Core API user.
* **PIPELINE_DB_USER** & **PIPELINE_DB_PWD**: role `pipeline`, the data ingestion pipeline user.
* **Why:** Enforces the principle of least privilege. Each application is restricted to the tables and operations it requires.

---

## Roles and Privileges

The database roles are technical users, not business identities. Which experiments and readings a signed-in user sees is decided by row-level security from the context `RlsConnectionProvider` sets per transaction from the Keycloak groups.

|     Role     |                                 Metadata tables                                  |                            JaVers `jv_*`                             |      `sensor_reading` and chunks       |              View `sensor_reading_secured`               |
|--------------|----------------------------------------------------------------------------------|----------------------------------------------------------------------|----------------------------------------|----------------------------------------------------------|
| `monteis_ts` | Owner, DDL (Flyway)                                                              | Owner                                                                | Owner, DDL                             | Owner                                                    |
| `core`       | SELECT, INSERT, UPDATE, DELETE; `USAGE, SELECT` on sequences; RLS on every table | SELECT, INSERT, UPDATE, DELETE; `USAGE, SELECT` on sequences; no RLS | no access                              | SELECT only, filtered by `can_access_sensor` in the view |
| `pipeline`   | no access                                                                        | no access                                                            | SELECT, INSERT, UPDATE, DELETE; no RLS | no access                                                |

* `core` and `pipeline` have `USAGE` on `public`. No role is a member of `pg_read_all_data` or `pg_write_all_data`; only explicit grants apply.
* The privileges of `core` on the metadata and `jv_*` tables come from `ALTER DEFAULT PRIVILEGES FOR ROLE monteis_ts IN SCHEMA public`. The baseline therefore revokes everything from `core` on `sensor_reading` and on `sensor_reading_secured`, and then grants only `SELECT` on the view.
* `pipeline` gets no default privileges, only the explicit grants on `sensor_reading` from the baseline.
* There is no RLS on the hypertable `sensor_reading`: TimescaleDB refuses compression and continuous aggregates on a hypertable with row security. `core` reads it only through the view `sensor_reading_secured`, which runs with the rights of `monteis_ts` and filters by `can_access_sensor`. The view has no `security_barrier` (it would stop `ORDER BY ... LIMIT` from reaching the index); queries of `core` on it therefore compare only timestamp, IDs and `das_key`, see the comment in `V1__baseline.sql`. TimescaleDB copies the grants of the hypertable to its chunks, so `core` has no access to the chunks either.
* The schemas of TimescaleDB (`_timescaledb_internal` and others) keep their default `USAGE` for `PUBLIC`; revoking it breaks all queries.
* `core` runs with `jit = off` (`ALTER ROLE core SET jit = off`): its queries are short, and JIT compilation cost more than a second on overestimated queries.
* Every future continuous aggregate also gets privileges for `core` through the default privileges. It needs a `REVOKE` and its own filtered view.

---

## Deployment Scenarios

### 1. AWS

* **Initialization:** The empty database `monteis` with TimescaleDB, the three roles and the default privileges are provisioned by the infrastructure, with the same result as [`docker/dataset-init/init.sql`](../docker/dataset-init/init.sql).
* **Migration:** Flyway runs as a standalone process (migration image) as `monteis_ts`, with `db/schema` as its only location.

### 2. Local Development (Docker Compose)

* **Initialization:** The database container mounts the [initialization script](../docker/dataset-init), which creates the extension, the roles and the default privileges.
* **Migration:** A Flyway container runs alongside the database as `monteis_ts`. By default it applies `db/schema` and `db/seed`; with `FLYWAY_LOCATIONS=filesystem:/flyway/sql/schema` (the `*-empty` Make targets) it applies the schema only.

### 3. Integration Testing (Testcontainers & Spring Boot)

* **Initialization:** Testcontainers start one isolated TimescaleDB instance with the same initialization script as local development.
* **Migration:** Spring Boot's auto-configured Flyway is disabled. Programmatic Java `@Bean` configurations read the environment variables, connect to the Testcontainer and run Flyway manually: the Core tests on `db/schema` and `db/seed`, the Pipeline tests on `db/schema` only.

