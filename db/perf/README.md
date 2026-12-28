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

The baseline for downsampling (MON-134) uses one year on a 2-minute grid, the fastest rate the DAS deliver today: `-v params=150 -v days=365 -v rows=39420000`. The readings follow a realistic series with alarm limits, mixed rates (2 min / 6 min / 1 h), outages and spikes, see the header of `generate_readings.sql`.

## Measure all read paths

`measure_read_paths.sh` measures the read paths of `core` on `sensor_reading` that the webapp uses, for a caller without visible readings, with one experiment and with all experiments: the measurement table (first page with the default sort, first page sorted by newest measurement in both directions, filter "newest measurement before today" as page and row count, trend of the last 4 days), the CSV export of the measurement table, the sensor detail and the chart (10 days as the webapp proposes, the whole range, the parameter with the `das_key` of its newest reading). Chart and trend are downsampled as `core` does it: the chart bucket is the one `ChartResolution` picks for the range (the script prints it), with the range widened to whole buckets, and the trend averages per hour. The chart is measured on a perf sensor with the fastest rate. The unfiltered row count reads no readings and is not measured. `core` reads `sensor_reading` only through `sensor_parameter` (see "Sensor readings: read access" in `db/schema/V1__baseline.sql`), and so do the queries here. "Now" is the newest reading plus one second, so the generated data looks like live operation. The SQL in `read-paths/` is the SQL jOOQ generates, taken from the log of the ITs (`-Dlogging.level.org.jooq.tools.LoggerListener=DEBUG`), with the values replaced by psql variables; the filtered and the export queries are built from the same parts, with the condition and select list `core` adds. When a query in `core` changes, take its SQL from the log again.

```shell
COLD=1 db/perf/measure_read_paths.sh timescale-db monteis /tmp/explain-read-paths 5
```

`COLD=1` restarts the database before the first run of every query, which empties PostgreSQL's buffer cache but not the page cache of the operating system.

## Measure the first page of the measurement table

`measure_find_paged.sh` measures `MeasurementQueryRepository.findPaged` for the first page (100 rows, default sort, no filter) without the trend: the page query and the unfiltered row count, as `core` sends them, for the same three callers. Unlike `measure_read_paths.sh` it times the real execution with psql (`\timing`, planning included) instead of `EXPLAIN ANALYZE`.

```shell
db/perf/measure_find_paged.sh timescale-db monteis 5
```

## Verify the continuous aggregate behaviour

`verify_cagg_invalidation.sql` checks what "ADR: Continuous Aggregate `sensor_reading_1h` für Chart und Trend" (chapter 9 of the architecture docs) assumes about TimescaleDB's invalidation engine: a refresh policy skips updates older than its window, real-time aggregation does not show updates to materialized buckets, a hierarchy must be refreshed bottom-up, and a retention policy on a lower aggregate wipes the aggregate above it on its next refresh. It prints PASS or FAIL per check; run it after every TimescaleDB upgrade. It needs the perf data, takes about a minute and removes everything it creates.

```shell
docker cp db/perf/verify_cagg_invalidation.sql timescale-db:/tmp/
docker exec timescale-db psql -U user -d monteis -f /tmp/verify_cagg_invalidation.sql
```

## Clean up

The generated data stays in the local database. To start over, recreate the container:

```shell
cd docker
docker compose --profile core --profile pipeline rm -sfv ts_db flyway-timescale
```

