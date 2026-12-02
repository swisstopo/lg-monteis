# Performance Scripts

Scripts for measuring the read paths of `core` on large amounts of readings (MON-250: A4.9, T6). **Local only.** This is not a Flyway location; the migration image does not contain it, and nothing here may run against AWS.

## Prerequisites

The local database with seed data (`db/seed`), for example:

```shell
cd docker
docker compose --profile core --profile pipeline up -d --wait ts_db
docker compose --profile core --profile pipeline up flyway-timescale
```

The scripts connect as the container's superuser (`user`) and switch to the role `core` with `SET ROLE` for the measurements.

## Generate readings

`generate_readings.sql` creates `params` sensors with one parameter each, assigns them round-robin to the experiments of the seed and writes `rows` readings spread over the last `days` days. It writes one day at a time, each in its own transaction, and prints a progress line per day. For reference: 20 million rows took about 7 minutes, 180 million (three months) about 70 minutes. The script needs a database without earlier perf sensors; if it stops halfway, start again on a fresh database (see Clean up).

```shell
docker cp db/perf/generate_readings.sql timescale-db:/tmp/
docker exec timescale-db psql -U user -d monteis -v params=500 -v days=10 -v rows=20000000 -f /tmp/generate_readings.sql
```

## Measure the overview query

`measure_overview.sh` runs the current and the previous form of the overview query with `EXPLAIN (ANALYZE, BUFFERS)` for a caller without visible readings, with one experiment and with all experiments, and prints the first and the median execution time. `SET ROLE` does not apply role settings, so `jit = off` of the role `core` has to be passed explicitly:

```shell
EXTRA="SET LOCAL jit = off;" db/perf/measure_overview.sh timescale-db monteis /tmp/explain-overview 5
```

## Measure all read paths

`measure_read_paths.sh` measures the read paths of `core` on `sensor_reading_secured` that the webapp uses, for the same three callers: the measurement table (first page with the default sort, first page sorted by newest measurement in both directions, filter "newest measurement before today" as page and row count, trend of the last 4 days), the CSV export of the measurement table, the sensor detail and the chart (10 days as the webapp proposes, the whole range, `das_key` of the newest reading). The unfiltered row count reads no readings and is not measured. "Now" is the newest reading plus one second, so the generated data looks like live operation. The SQL in `read-paths/` is the SQL jOOQ generates, taken from the log of the ITs (`-Dlogging.level.org.jooq.tools.LoggerListener=DEBUG`), with the values replaced by psql variables; the filtered and the export queries are built from the same parts, with the condition and select list `core` adds. When a query in `core` changes, take its SQL from the log again.

```shell
COLD=1 db/perf/measure_read_paths.sh timescale-db monteis /tmp/explain-read-paths 5
BARRIER=on COLD=1 db/perf/measure_read_paths.sh timescale-db monteis /tmp/explain-read-paths-barrier 5
```

`COLD=1` restarts the database before the first run of every query, which empties PostgreSQL's buffer cache but not the page cache of the operating system. `BARRIER=on` switches `security_barrier` on for the measurement and resets it afterwards.

## Clean up

The generated data stays in the local database. To start over, recreate the container:

```shell
cd docker
docker compose --profile core --profile pipeline rm -sfv ts_db flyway-timescale
```

