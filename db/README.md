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

* **DB_FLYWAY_USER** & **DB_FLYWAY_PWD**: role `monteis`. It owns the database and therefore the schema `public`, and it owns every object Flyway creates.
* **Why:** Only this role executes Flyway migrations. Separating it from the application roles ensures runtime applications cannot alter the database structure.

### Application Roles (DML)

* **CORE_DB_USER** & **CORE_DB_PWD**: role `core`, the Core API user.
* **PIPELINE_DB_USER** & **PIPELINE_DB_PWD**: role `pipeline`, the data ingestion pipeline user.
* **Why:** Enforces the principle of least privilege. Each application is restricted to the tables and operations it requires.

---

## Roles and Privileges

The database roles are technical users, not business identities. Which experiments and readings a signed-in user sees is decided by row-level security from the context `RlsConnectionProvider` sets per transaction from the Keycloak groups.

|    Role    |                                 Metadata tables                                  |                            JaVers `jv_*`                             |                      `sensor_reading` and chunks                      |
|------------|----------------------------------------------------------------------------------|----------------------------------------------------------------------|-----------------------------------------------------------------------|
| `monteis`  | Owner, DDL (Flyway)                                                              | Owner                                                                | Owner, DDL                                                            |
| `core`     | SELECT, INSERT, UPDATE, DELETE; `USAGE, SELECT` on sequences; RLS on every table | SELECT, INSERT, UPDATE, DELETE; `USAGE, SELECT` on sequences; no RLS | SELECT only; no RLS, read only through `sensor_parameter` (see below) |
| `pipeline` | no access                                                                        | no access                                                            | SELECT, INSERT, UPDATE, DELETE; no RLS                                |

* `core` and `pipeline` have `USAGE` on `public`. No role is a member of `pg_read_all_data` or `pg_write_all_data`; only explicit grants apply.
* The privileges of `core` on the metadata and `jv_*` tables come from `ALTER DEFAULT PRIVILEGES IN SCHEMA public` at the top of `V1__baseline.sql` (no `FOR ROLE`: it applies to the owner running Flyway, `monteis` locally, `monteis_ts` in AWS). The baseline therefore revokes everything from `core` on `sensor_reading` and then grants only `SELECT`.
* `pipeline` gets no default privileges, only the explicit grants on `sensor_reading` from the baseline.
* There is no RLS on the hypertable `sensor_reading`: TimescaleDB refuses compression and continuous aggregates on a hypertable with row security. The database does not filter the readings for `core`. `core` reads them only through the parameters it can see: every query starts from `sensor_parameter` (policy `sensor_parameter_read`, `can_access_sensor`), filters `deleted_at IS NULL` and reaches `sensor_reading` only by `sensor_reading.sensor_parameter_id = sensor_parameter.id`, for example through `LatestReadingProjections.LATEST_READINGS`. Readings without a parameter and readings of soft-deleted parameters are therefore never read. See "Sensor readings: read access" in `V1__baseline.sql`.
* This rule lives in the queries of `core`, not in the database. `SensorReadingAccessPathIT` guards it: it plans every query of `core` on `sensor_reading` as `core` and fails when a scan of the readings is not reached through a visible parameter; it also fails when a class or method of `core` reads readings without being run by the test, and when a string literal in `core` names `sensor_reading` (no plain SQL). A change to that test needs a review.
* TimescaleDB copies the grants of the hypertable to its chunks, so `core` can read the chunks as well, but cannot write them.
* The schemas of TimescaleDB (`_timescaledb_internal` and others) keep their default `USAGE` for `PUBLIC`; revoking it breaks all queries.
* `core` runs with `jit = off` (`ALTER ROLE core SET jit = off`): its queries are short, and JIT compilation cost more than a second on overestimated queries.
* Every future continuous aggregate also gets privileges for `core` through the default privileges. It needs `REVOKE ALL` and `GRANT SELECT` like `sensor_reading`, and its readers must follow the same access path and be added to `SensorReadingAccessPathIT`.

---

## Deployment Scenarios

### 1. AWS

* **Initialization:** The empty database `monteis` with TimescaleDB, the three roles and the default privileges are provisioned by the infrastructure, with the same result as [`docker/dataset-init/init.sql`](../docker/dataset-init/init.sql).
* **Migration:** Flyway runs as a standalone process (migration image) as `monteis`, with `db/schema` as its only location.

### 2. Local Development (Docker Compose)

* **Initialization:** The database container mounts the [initialization script](../docker/dataset-init), which creates the extension, the roles and the default privileges.
* **Migration:** A Flyway container runs alongside the database as `monteis`. By default it applies `db/schema` and `db/seed`; with `FLYWAY_LOCATIONS=filesystem:/flyway/sql/schema` (the `*-empty` Make targets) it applies the schema only.

### 3. Integration Testing (Testcontainers & Spring Boot)

* **Initialization:** Testcontainers start one isolated TimescaleDB instance with the same initialization script as local development.
* **Migration:** Spring Boot's auto-configured Flyway is disabled. Programmatic Java `@Bean` configurations read the environment variables, connect to the Testcontainer and run Flyway manually: the Core tests on `db/schema` and `db/seed`, the Pipeline tests on `db/schema` only.

