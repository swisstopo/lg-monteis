# Findings for the DEV team â€” `lg-monteis@mon-250-combine-dbs` vs. the cloud single-DB setup (MON-252 Bolt 1)

- **From:** MONTEIS infra (MON-252, single-database refactoring, Bolt 1 "Prepare")
- **To:** MONTEIS DEV team (owners of `lg-monteis`)
- **Reviewed:** branch `mon-250-combine-dbs` at commit `af37eb2f` (merge-base with `main` `398b30ef`), 2026-12-10. Line numbers refer to that commit.
- **Purpose:** what the cloud database will look like when your branch is deployed, what we need from you before the cutover (Bolt 2), and what we checked and found compatible. Item **(a)** is the only change we ask for; (e) and (f) need a decision or a heads-up; the rest is information and small cleanups.

## What the cloud provides after Bolt 1 (context for all items)

On the existing CloudNativePG cluster `timescaledb` (namespace `monteis-dev`, service `timescaledb-rw:5432`):

| Item                                                             | Cloud state after Bolt 1                                                  | Local equivalent (`docker/dataset-init/init.sql`) |
| ---------------------------------------------------------------- | ------------------------------------------------------------------------- | ------------------------------------------------- |
| Database                                                         | `monteis`, schema `public`                                                | `monteis` (`POSTGRES_DB`)                         |
| Database owner (runs Flyway)                                     | role **`monteis_ts`**                                                     | role **`monteis`** (line 17â€“18)                 |
| Extension `timescaledb` in `monteis`                             | created by the infrastructure (CNPG `Database` resource)                  | line 13                                           |
| Roles `core`, `pipeline` (LOGIN)                                 | exist (cluster-wide CNPG managed roles)                                   | lines 22â€“23                                     |
| `jit`                                                            | **off for the whole cluster** (`postgresql.parameters.jit: "off"`)        | `ALTER ROLE core SET jit = off` (line 29)         |
| `GRANT USAGE ON SCHEMA public TO core, pipeline`                 | **not done by the infrastructure** â†’ item (a)                           | line 31                                           |
| Default privileges for `core` (table DML, sequence USAGE/SELECT) | **not done by the infrastructure** â†’ item (a)                           | lines 36â€“39                                     |
| PostgreSQL / TimescaleDB                                         | 18.4 / 2.28.1 (`timescale/timescaledb-ha:pg18.4-ts2.28.1`, digest-pinned) | `timescale/timescaledb:latest-pg18`               |

CloudNativePG can declare databases, owners, extensions and roles, but not schema grants or default privileges. We decided (MON-252 requirements Q2=A) that these two statements live with the schema they protect, in your `V1__baseline.sql`, rather than in a separate infrastructure job.

## (a) Request: add the schema grant and the default privileges at the top of `V1__baseline.sql`

**What:** add these statements at the **top** of `db/schema/V1__baseline.sql`, before the first `CREATE TABLE`/`CREATE TYPE`:

```sql
-- Database setup that cannot be declared in CloudNativePG (MON-252, Q2=A).
-- Runs as the database owner (the role that runs Flyway: monteis locally,
-- monteis_ts in AWS), so no owner name is hardcoded.
GRANT USAGE ON SCHEMA public TO core, pipeline;

-- core reads and writes every table the owner creates from here on; the
-- Grants section at the end takes sensor_reading away again (SELECT only).
-- pipeline gets no default privileges, only the explicit sensor_reading grant.
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO core;
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO core;
```

**Why exactly these:** they mirror what `docker/dataset-init/init.sql` gives the roles locally (line 31: `USAGE` on `public` for `core` and `pipeline`; lines 36â€“39: table `SELECT, INSERT, UPDATE, DELETE` and sequence `USAGE, SELECT` for `core`, nothing for `pipeline`), and what your `db/README.md` documents (line 47). Without them, in the cloud:

- `core` and `pipeline` cannot use schema `public` at all, and
- `core` has no privileges on any table except `sensor_reading` (which V1 grants explicitly at lines 656â€“657): meta tables, `jv_*` and `shedlock` fail with `permission denied` (SQLSTATE 42501, which `core` maps to HTTP 403).

**Why without `FOR ROLE` and at the top:**

- `ALTER DEFAULT PRIVILEGES` without `FOR ROLE` applies to the role that executes it, i.e. the owner running Flyway. That is `monteis` locally and `monteis_ts` in AWS, so the script works in both places without naming the owner (see (b)).
- Default privileges only apply to objects created **after** they are set, so the statements must run before the tables are created.
- The owner may grant `USAGE` on `public`: since PostgreSQL 15 `public` is owned by `pg_database_owner`, and the database owner is a member of it.

**Compatibility with your local setup:** keeping `init.sql` lines 31â€“39 as they are is harmless. Locally the role `monteis` then sets the same default privileges a second time (same grantor, same grantee) and the `GRANT USAGE` is repeated, which PostgreSQL treats as a no-op. You may also drop lines 31â€“39 from `init.sql` so that both environments rely on V1 only; then update the comment in V1 lines 10â€“12 ("the default privileges of monteis for core come from the database setup").

**Timing:** needed before the first cloud Flyway run in Bolt 2. Bolt 1 does not depend on it. Because V1 is not yet applied in any shared environment ("every environment starts empty", `db/README.md` line 5), editing V1 is still safe; after the first cloud run it would change the Flyway checksum.

## (b) Owner role: `monteis_ts` in the cloud, `monteis` locally

- The cloud database `monteis` is owned by **`monteis_ts`**, the existing owner role of the CNPG cluster. Flyway will run as `monteis_ts` (credentials from the CNPG-generated Secret `timescaledb-app`).
- Locally the owner is `monteis` (`docker/dataset-init/init.sql` line 17â€“18, `docker/.env.example.local` lines 8â€“9, `db/README.md` line 26).
- `V1__baseline.sql` does not hardcode the owner today â€” please keep it that way: no `FOR ROLE monteis`, no `OWNER TO monteis`, no `SET ROLE monteis` in any versioned migration. With the item (a) statements written without `FOR ROLE`, both environments behave the same.
- `db/README.md` line 26 ("role `monteis` â€¦ owns every object Flyway creates") is correct locally; you may add that the cloud owner is `monteis_ts`.

## (c) `jit` is off for the whole cloud cluster

- In the cloud, `jit = off` is a cluster-wide PostgreSQL parameter (Bolt 1, `kubernetes/timescaledb/base/cluster.yaml` in `lg-monteis-infra`). It applies to every role and database on the cluster, including `core`.
- You need nothing in V1 for this. The local `ALTER ROLE core SET jit = off` (`docker/dataset-init/init.sql` line 29) can stay; it gives the same effect for `core` locally.

## (d) Predefined-role memberships stay until Bolt 3 â€” `pipeline` per-table grants needed before then

- In the cloud, the CNPG managed roles currently have predefined-role memberships: `core` is in `pg_read_all_data`; `pipeline` is in `pg_read_all_data` and `pg_write_all_data` (the old TimescaleDB setup relies on them). Bolt 1 deliberately leaves them unchanged; they are removed in Bolt 3 ("role narrowing").
- Consequence between the Bolt 2 cutover and Bolt 3: on the merged database `pipeline` can read and write **every** table in `monteis` â€” meta tables (RLS still applies on the 9 RLS tables), `jv_*` and `shedlock` (no RLS). This contradicts the "pipeline: no access" model in `db/README.md` line 47 ("No role is a member of `pg_read_all_data` or `pg_write_all_data`"). For `core`, `pg_read_all_data` adds nothing that matters beyond its explicit grants.
- What we need **before Bolt 3**: confirmation that V1's explicit grants are complete for `pipeline` without the memberships, i.e. that `pipeline` needs only `SELECT, INSERT, UPDATE, DELETE ON sensor_reading` (line 658) plus `USAGE` on `public` (item (a)). FK checks of `sensor_reading_sensor_parameter_fk` run as the table owner, so `pipeline` needs no grant on `sensor_parameter`. If `pipeline` reads anything else (e.g. `measurement_status` is a type and needs none; any lookup table would), please add the grant in a new versioned migration. Once the memberships are gone, a missing grant shows up as SQLSTATE 42501 in `pipeline`.

## (e) Env-key contract for `core`: `CORE_DB_*` on the branch vs. `SPRING_DATASOURCE_*` in our plan â€” please choose one for Bolt 2

- Your branch: `core/src/main/resources/application-prod.properties` lines 10â€“12 read `${CORE_DB_JDBC_URL}`, `${CORE_DB_USER}`, `${CORE_DB_PWD}` (renamed from `CORE_META_DB_JDBC_URL` / `CORE_APP_META_DB_USER` / `CORE_APP_META_DB_PWD` on `main`).
- Our plan for the `core` Kubernetes overlay (Bolt 2): set `SPRING_DATASOURCE_URL` / `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD`. Spring Boot's relaxed binding gives environment variables precedence over the properties file, so this works either way, but two names for one value invite drift.
- `pipeline` has no `application-prod.properties` and already relies on `SPRING_DATASOURCE_*` in the cloud.
- **Please decide** which contract `core` uses in prod: (1) keep `CORE_DB_*` (we set those three keys in the overlay), or (2) drop the three lines from `application-prod.properties` and use `SPRING_DATASOURCE_*` like `pipeline`. The old `CORE_META_DB_*` / `CORE_APP_META_DB_*` keys are dead on your branch either way; we remove them from the overlay in Bolt 2.
- Values in the cloud: URL `jdbc:postgresql://timescaledb-rw.monteis-dev.svc:5432/monteis`, user `core`, password from Secrets Manager `monteis-dev/core/db-credentials` (synced by ESO; never in git).

## (f) Migration image: new path, build trigger and a Renovate timing risk for the existing Jobs

- **New path:** `docker/migration/Dockerfile` line 33 copies `db/schema` to `/flyway/sql/schema`. The old image paths `/flyway/sql/meta` and `/flyway/sql/ts` no longer exist.
- **Built only on push to `main`:** `.github/workflows/build-and-release-migration.yml` lines 6â€“11 (paths `db/schema/**`, `docker/migration/Dockerfile`). No image exists for the branch until it is merged.
- **`FLYWAY_LOCATIONS` is not set in the image:** the Dockerfile header (lines 10â€“11) says "the location is fixed to the baked path below", but there is no `ENV FLYWAY_LOCATIONS`; Flyway's default `filesystem:sql` happens to find `schema/` recursively. We will set `FLYWAY_LOCATIONS=filesystem:/flyway/sql/schema` explicitly in the Bolt 2 Job. Please either add `ENV FLYWAY_LOCATIONS=filesystem:/flyway/sql/schema` or correct the comment.
- **Timing risk (important):** `lg-monteis-k8s/renovate.json` (rule "migration service", `automerge: true`) automatically bumps the migration image digest in `migration/base/kustomization.yaml` after the render gate. The existing Jobs `meta-migrate` and `ts-migrate` still point at the **old** paths (`FLYWAY_LOCATIONS` = `filesystem:/flyway/sql/meta` and `â€¦/ts` in the overlays). If your merge to `main` produces a new migration image **before** our Bolt 2 cutover, Renovate would roll it into the old Jobs and they would fail (no migrations found at those paths). Please **tell us before merging `mon-250-combine-dbs` to `main`**, so we can pause the Renovate rule for the migration image or schedule the cutover together.

## (g) Behaviour change for `pipeline`: new FK on `sensor_reading.sensor_parameter_id`

- `V1__baseline.sql` lines 496â€“499: `sensor_reading_sensor_parameter_fk` references `sensor_parameter (id)` with `ON DELETE SET NULL`. In the old two-DB model there was no such constraint (the parameters lived in the other database).
- Inserts with an unknown non-NULL `sensor_parameter_id` now fail with SQLSTATE **23503** (foreign-key violation); NULL is accepted (comment lines 474â€“486).
- Please make sure the ingest path in `pipeline` handles 23503 deliberately (write NULL and backfill later, or route to a dead-letter path), so a single unknown id does not fail a whole batch or block a Kafka partition.

## (h) Every environment starts empty â€” no data migration

- `db/README.md` line 5 and V1 lines 7â€“8: every environment starts with an empty database; only the schema is migrated.
- Infra does **not** copy data from the RDS meta database or from the old TimescaleDB database `monteis_ts` into `monteis`. If DEV/test data in dev is needed after the cutover, it must come from the application (e.g. re-ingest, re-sync from Fulcrum) or a separate, explicitly requested task. The old databases stay readable until Bolt 3.

## (i) Small cleanups on the branch (no blocker)

1. **Orphaned seed file:** `db/timescale/seed/R__seed_dev_data.sql` belongs to the two-DB model; no Flyway location, compose mount or codegen path references it. Safe to delete (with the then-empty `db/timescale/`).
2. **Dangling `db/archive/` references:** `db/README.md` line 13 and `V1__baseline.sql` lines 5â€“6 refer to `db/archive/{meta,timescale}`, but no `db/archive/` directory exists on the branch. Add the directory or reword the references (e.g. "see git history before MON-250").
3. **Stale comment:** `docker/.env.example.local` line 11 says core is "read-only on the view sensor_reading_secured"; that view no longer exists.
4. **Wrong `.trivyignore` reference:** `docker/migration/Dockerfile` line 6 says the waivers are in the repo-root `.trivyignore`; the workflow uses `docker/migration/.trivyignore` (`build-and-release-migration.yml` line 98).
5. **Floating local image tag:** `timescale/timescaledb:latest-pg18` in `docker/compose.yml` line 6, `db/codegen/start-codegen-db.groovy` line 20 and `core/src/test/java/ch/swisstopo/monteis/core/itconfig/TestcontainersConfiguration.java` line 25. Local only, but it drifts from the cloud (PG 18.4 / TimescaleDB 2.28.1). Consider pinning `timescale/timescaledb:2.28.1-pg18` (by digest if Renovate should track it) so local, ITs and codegen match the cloud version.

## (j) Confirmed compatible

- **PostgreSQL 18 + `uuidv7()`:** V1 uses `DEFAULT uuidv7()` on 8 tables (e.g. lines 90, 99, 108, 129, 166, 294, 327, 342). The cloud image is PostgreSQL 18.4 (verified from the image labels), so the built-in `uuidv7()` is available.
- **TimescaleDB:** the cloud image ships TimescaleDB 2.28.1; the extension is created in `monteis` by the infrastructure before Flyway runs (the owner cannot create it, it is not a trusted extension).
- **One Flyway line:** `db/schema` with the default history table `flyway_schema_history` in `public` fits the single database; no second history table or schema is needed.
- **No FDW:** V1 does not use `postgres_fdw`, the foreign server or `fdw_user`; the cloud keeps `fdw_user` only for the old databases until Bolt 3.
- **Roles `core` and `pipeline`:** exist in the cloud with these exact names, which V1 hardcodes (lines 656â€“658).

## Summary of asks

| #   | Ask                                                                                                                           | Needed by                                  |
| --- | ----------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------ |
| (a) | Add `GRANT USAGE ON SCHEMA public â€¦` + two `ALTER DEFAULT PRIVILEGES IN SCHEMA public â€¦` at the top of V1 (no `FOR ROLE`) | before the first cloud Flyway run (Bolt 2) |
| (d) | Confirm `pipeline`'s explicit grants are complete without `pg_read_all_data`/`pg_write_all_data`                              | before Bolt 3                              |
| (e) | Choose `CORE_DB_*` or `SPRING_DATASOURCE_*` for `core` prod                                                                   | before Bolt 2                              |
| (f) | Tell infra before merging the branch to `main`; set or correct `FLYWAY_LOCATIONS` in the image                                | before the merge                           |
| (g) | Handle SQLSTATE 23503 in the `pipeline` ingest path                                                                           | before Bolt 2                              |
| (i) | Optional cleanups                                                                                                             | any time                                   |
