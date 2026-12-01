# Migrationsplan: Fusion Meta-DB + TimescaleDB

Die Meta-DB und die TimescaleDB werden zu **einer** Datenbank mit **einem** Schema `public` zusammengeführt; Die FDW-Extension entfällt, weil dies der Engpass beim Lesen der Zeitreihen ist. Dieser Plan deckt nur den App-Teil (`lg-monteis`) ab. Jede Umgebung startet mit einer leeren Datenbank; übernommen wird nur das Flyway-DDL. In Testcontainers spielt Flyway zusätzlich die Seed-Daten aus `db/seed` ein.

**Neu**

- Soft-Delete für Sensor-Parameter (A5): `sensor_parameter.deleted_at`, Filter in allen Lesepfaden von `core`, partieller Unique-Index für `(sensor_id, das_parameter_alias)`. Kein Wiederherstellen.
- Die Bereinigung soft-gelöschter Parameter (Tombstone und Cache-Eviction als Voraussetzung, Messwerte auf `NULL`, danach hartes Löschen) ist ein Folgeticket, siehe Abschnitt „Folgeticket: Bereinigung gelöschter Sensor-Parameter".
- Kafka-Reset bei der Umstellung: `internal-sensor-config` wird neu angelegt, die Offsets auf `internal-normalized` werden auf `latest` gesetzt.
- Rechte auf die JaVers-Tabellen `jv_*` stehen explizit in der Rechtematrix und im Permissions-IT.
- FDW-Kommentare in `QueryTimingListener` werden angepasst. Der View `sensor_reading_secured` bleibt, liest aber lokal statt über die FDW; der Leak-Test „through the secured view" in `MeasurementQueryRepositoryIT` bleibt gültig.
- Die Overview-Abfrage (`OverviewQueryRepository`) wird so umgebaut, dass sie nicht mehr die ganze Tabelle durchsucht, wenn ein Benutzer kaum Messwerte sieht.
- Die Seed-Daten bleiben für lokale Tests: `db/meta/seed` und `db/timescale/seed` werden zu einer Location `db/seed` zusammengeführt, die nur lokal und in Testcontainers läuft, nie in AWS.
- Lokal bleibt die TimescaleDB (`ts_db`, `flyway-timescale`) und nimmt die Meta-Tabellen auf; `metadata_db` und `flyway-metadata` entfallen (A2.2).

**Entschieden**

- Gelöschte Sensor-Parameter werden in diesem Ticket nur soft gelöscht; ihre Messwerte bleiben erhalten. Es gibt kein Wiederherstellen. Die Bereinigung per Cron-Job folgt in einem eigenen Ticket.
- Keine RLS auf der Hypertable `sensor_reading`, sondern ein gefilterter View `sensor_reading_secured` mit Owner-Rechten; `core` hat keinen Grant auf die Tabelle. Grund: TimescaleDB lehnt Kompression und Continuous Aggregates auf einer Hypertable mit RLS ab (`columnstore cannot be used on table with row security`, `cannot create continuous aggregate on hypertable with row security`), beide sind für später geplant (arc42, Szenario 8). Ohne Grant auf die Tabelle hat `core` auch keinen Zugriff auf die Chunks.
- Der View `sensor_reading_secured` hat `security_barrier`: Er läuft mit Owner-Rechten und ist der einzige Schutz der Messwerte, also läuft sein Filter vor jeder Bedingung des Aufrufers. **Hinweis:** Das kostet Planqualität. Bedingungen auf Zeit, Parameter-ID und `das_key` erreichen die Hypertable weiterhin, ein `ORDER BY … LIMIT` des Aufrufers aber nicht; dann werden alle sichtbaren Messwerte gelesen und sortiert. Vormessung vom 2026-12-01 (lokal, 5 Mio. Zeilen über 10 Tage, 500 Parameter, von Hand geschriebene Näherungen der Abfragen, je dritter Lauf): Overview „letzte 100 Messwerte" für einen Benutzer mit allen Experimenten 1 458 ms mit gegenüber 2 ms ohne, letzter Messwert je Parameter 1 667 ms gegenüber 11 ms, Chart über 7 Tage 6,7 ms gegenüber 2,5 ms; ohne sichtbare Messwerte ist die Overview mit `security_barrier` schneller (16 ms gegenüber 4 806 ms). Dieselbe Wirkung dokumentiert der Kommentar in Meta V6. Der Schalter lässt sich jederzeit umlegen (`ALTER VIEW … SET (security_barrier = …)`, ohne Auswirkung auf Codegen und App). T6 misst beide Varianten nach A4 auf 3 Monaten Daten und entscheidet, ob es dabei bleibt.

## Zielbild

- Eine PostgreSQL-18-Datenbank `monteis` mit TimescaleDB, Owner `monteis_ts`, ein einziges Schema `public`. Der Name gilt in jeder Umgebung (lokal, Testcontainers, CI, AWS). Weil `public` seit PostgreSQL 15 der Rolle `pg_database_owner` gehört, ist damit auch `monteis_ts` Owner von `public`. Lokal und in Tests das Image `timescale/timescaledb:latest-pg18`.
- Keine FDW-Objekte: weder Extension `postgres_fdw` noch Server `timescale_server`, User Mapping oder Foreign Table `raw_sensor_reading`.
- `sensor_reading` ist eine lokale Hypertable ohne RLS. `core` liest sie nur über den View `sensor_reading_secured`, der mit den Rechten von `monteis_ts` läuft und selbst filtert (siehe SQL unten); `pipeline` schreibt und liest direkt auf der Tabelle.
- FK `sensor_reading.sensor_parameter_id → sensor_parameter.id ON DELETE SET NULL`. `NULL` ist erlaubt; eine unbekannte Nicht-NULL-ID weist die Datenbank mit `23503` ab. In diesem Ticket löscht die App keinen Parameter hart; der FK ist die Grundlage für das Folgeticket.
- Soft-Delete: Ein entfernter Parameter bekommt `deleted_at = now()` und bleibt als Zeile bestehen. `core` zeigt ihn nirgends mehr an, und seine Messwerte sind über `sensor_reading_secured` unsichtbar. Die Pipeline erfährt in diesem Ticket nichts davon: Ihr Cache behält die ID, und neue Messwerte seines DAS-Keys werden weiter mit ihr geschrieben. Der FK ist erfüllt, weil die Zeile existiert, und `core` sieht diese Messwerte ebenfalls nicht.
- Jede Umgebung (lokal, Testcontainers, CI, AWS) startet leer. Flyway läuft als `monteis_ts` und wendet `db/schema/V1__baseline.sql` an; spätere Änderungen folgen ab `V2__…`. In AWS ist `db/schema` die einzige Location, die Datenbank bleibt ohne Daten. Lokal (geseedete Make-Ziele, Compose) und in Testcontainers (Core-ITs, E2E) kommt die repeatable Location `db/seed` dazu. Flyway bleibt ausserhalb der Apps (Migration-Image, Jobs, Tests und Codegen programmatisch).
- Backfill: Das Reprocessing ordnet Messwerte mit `sensor_parameter_id = NULL` dem aktuellen Parameter mit demselben DAS-Key zu. Wird unter dem DAS-Key eines soft-gelöschten Parameters ein neuer Parameter angelegt, überschreibt dessen Config den Cache-Eintrag; ab dann erhält er die neuen Messwerte. Messwerte, die zwischen Soft-Delete und Neuanlage geschrieben wurden, tragen die ID des gelöschten Parameters, sind für den Backfill (nur `NULL`) nicht erreichbar und werden erst bei der Bereinigung im Folgeticket zugeordnet.

### Erstellung `db/schema/V1__baseline.sql`

- Meta-Teil aus einem Schema-only-Export eines frischen Setups auf dem letzten Stand von `db/meta/schema` und `db/timescale/schema` zum Zeitpunkt der Umsetzung. Entfernt werden: Extension `postgres_fdw`, Server `timescale_server`, User Mapping, Foreign Table `raw_sensor_reading`, der alte View `sensor_reading_secured` (er wird im Zeitreihen-Teil neu angelegt), Owner-Angaben und alle Grants an alte Rollen.
- Erhalten bleiben: RLS-Funktionen (`can_access_experiment`, `can_access_sensor`, `can_write_experiment`, `can_write_an_experiment_of_sensor`), alle Policies, die JaVers-Tabellen und -Sequenzen aus Meta V4, das Enum `unit` (`range_category` gab es in der Meta-DB nie, die Foreign Table führte `status` als `TEXT`; es entsteht im Zeitreihen-Teil unten), alle Indizes und die weiterhin gültigen Kommentare (Index-Begründungen aus TS V1/V3, RLS-Begründungen aus Meta V6/V10).
- Geändert gegenüber dem Export (Soft-Delete, A5): `sensor_parameter` bekommt `deleted_at TIMESTAMPTZ` (nullable). Der Unique-Constraint `(sensor_id, das_parameter_alias)` aus Meta V9 wird durch einen partiellen Unique-Index ersetzt, damit ein Parameter mit demselben Alias neu angelegt werden kann, solange der gelöschte noch existiert. Die Policy `sensor_parameter_read` bleibt unverändert (Begründung unter „Hinweise zu A5"):

```sql
ALTER TABLE sensor_parameter ADD COLUMN deleted_at TIMESTAMPTZ;
-- ersetzt UNIQUE (sensor_id, das_parameter_alias) aus Meta V9
CREATE UNIQUE INDEX sensor_parameter_sensor_alias_active_key
    ON sensor_parameter (sensor_id, das_parameter_alias)
    WHERE deleted_at IS NULL;
```

- Zeitreihen-Teil von Hand, nach `sensor_parameter` (nicht aus dem Export, der Timescale-Interna enthält):

```sql
-- 1. Enum + Tabelle (Spiegel von TS V1..V4, ergänzt um FK auf sensor_parameter)
CREATE TYPE range_category AS ENUM ('too_low', 'correct', 'too_high');

CREATE TABLE sensor_reading (
    "timestamp"          TIMESTAMPTZ NOT NULL,
    das_key              VARCHAR(500) NOT NULL,
    raw_value            DOUBLE PRECISION NOT NULL,
    norm_value           DOUBLE PRECISION,
    version              SMALLINT DEFAULT 0,
    status               range_category,
    sensor_parameter_id  UUID,
    PRIMARY KEY ("timestamp", das_key),
    CONSTRAINT sensor_reading_sensor_parameter_fk
        FOREIGN KEY (sensor_parameter_id) REFERENCES sensor_parameter(id)
        ON DELETE SET NULL
);

CREATE INDEX sensor_reading_das_key_time_idx
    ON sensor_reading (das_key, "timestamp" DESC);
CREATE INDEX sensor_reading_sensor_parameter_time_idx
    ON sensor_reading (sensor_parameter_id, "timestamp" DESC);

SELECT create_hypertable('sensor_reading', 'timestamp', create_default_indexes => FALSE);

-- 2. Lesezugriff für core: View mit Owner-Rechten statt RLS auf der Hypertable
-- (RLS würde Kompression und Continuous Aggregates verhindern). Der View läuft als
-- monteis_ts, für den die RLS auf sensor_parameter nicht greift; er wiederholt
-- deshalb die Leseregel von sensor_parameter_read selbst (can_access_sensor). Die
-- Funktionen lesen die transaktionslokalen Settings des Aufrufers. IN-Subselect
-- statt Join: die sichtbaren Parameter werden einmal berechnet (hashed subplan),
-- nicht can_access_sensor je Messwert. NULL-Zuordnungen und Messwerte
-- soft-gelöschter Parameter bleiben unsichtbar. Mit security_barrier: der Filter des
-- Views läuft vor jeder Bedingung des Aufrufers; nur leakproof Bedingungen (Vergleiche
-- auf timestamp, uuid, text) werden weiter in die Index-Scans geschoben.
CREATE VIEW sensor_reading_secured WITH (security_barrier = true) AS
SELECT r."timestamp", r.das_key, r.raw_value, r.norm_value, r.version, r.status,
       r.sensor_parameter_id
FROM sensor_reading r
WHERE r.sensor_parameter_id IN (SELECT sp.id
                                FROM sensor_parameter sp
                                WHERE sp.deleted_at IS NULL
                                  AND can_access_sensor(sp.sensor_id));

-- 3. Grants: die Default Privileges von monteis_ts geben core CRUD auf jede neue Tabelle
-- und jeden View. core bekommt auf sensor_reading nichts (damit auch nichts auf die
-- Chunks) und auf den View nur SELECT.
REVOKE ALL ON sensor_reading FROM core;
REVOKE ALL ON sensor_reading_secured FROM core;
GRANT SELECT ON sensor_reading_secured TO core;
GRANT SELECT, INSERT, UPDATE, DELETE ON sensor_reading TO pipeline;
```

- Alte Migrationen ziehen nach `db/archive/meta` und `db/archive/timescale` um und liegen damit ausserhalb jeder Flyway-Location.
- Seeds: `db/meta/seed/R__seed_dev_data.sql` und `db/timescale/seed/R__seed_dev_data.sql` werden zu `db/seed/R__seed_dev_data.sql` zusammengeführt, zuerst der Meta-Teil, danach `sensor_reading`, weil der FK die `sensor_parameter`-Zeilen voraussetzt. Das `TRUNCATE … CASCADE` des Meta-Teils leert über den FK jetzt auch `sensor_reading`. Der Kommentar, die IDs zwischen zwei Datenbanken von Hand synchron zu halten, entfällt.

## Rollen und Rechte

Die DB-Rollen sind technische Benutzer, keine fachlichen Identitäten. Welche Experimente und Messwerte ein angemeldeter Benutzer sieht, entscheidet RLS anhand des Kontexts, den `RlsConnectionProvider` aus den Keycloak-Gruppen setzt.

|    Rolle     |                                      Meta-Tabellen                                      |                 JaVers `jv_*` (4 Tabellen, 3 Sequenzen)                  |        `sensor_reading` und Chunks        |              View `sensor_reading_secured`              |
|--------------|-----------------------------------------------------------------------------------------|--------------------------------------------------------------------------|-------------------------------------------|---------------------------------------------------------|
| `monteis_ts` | Owner, DDL (Flyway)                                                                     | Owner                                                                    | Owner, DDL                                | Owner                                                   |
| `core`       | SELECT, INSERT, UPDATE, DELETE; `USAGE, SELECT` auf Sequenzen; RLS je Tabelle wie heute | SELECT, INSERT, UPDATE, DELETE; `USAGE, SELECT` auf Sequenzen; keine RLS | kein Zugriff                              | nur SELECT, gefiltert durch `can_access_sensor` im View |
| `pipeline`   | kein Zugriff                                                                            | kein Zugriff                                                             | SELECT, INSERT, UPDATE, DELETE; keine RLS | kein Zugriff                                            |

- `core` und `pipeline` erhalten `USAGE` auf `public`. Keine Rolle ist Mitglied von `pg_read_all_data` oder `pg_write_all_data`; es gelten nur explizite Grants.
- Die Rechte von `core` auf Meta- und `jv_*`-Tabellen kommen aus `ALTER DEFAULT PRIVILEGES FOR ROLE monteis_ts IN SCHEMA public`: `SELECT, INSERT, UPDATE, DELETE` auf Tabellen und Views und `USAGE, SELECT` auf Sequenzen, jeweils an `core`. Deshalb entzieht die Baseline `core` auf `sensor_reading` und auf `sensor_reading_secured` alle Rechte (`REVOKE ALL`) und vergibt danach nur `SELECT` auf den View.
- `pipeline` erhält keine Default Privileges, nur die expliziten Grants auf `sensor_reading` aus der Baseline; sonst bekäme die Pipeline CRUD auf alle Meta-Tabellen. `pipeline` braucht keinen Benutzerkontext, deshalb gibt es auf `sensor_reading` keine RLS.
- Chunks: TimescaleDB überträgt die Grants der Hypertable auf die Chunks. Weil `core` auf `sensor_reading` keinen Grant hat, hat es auch auf keinen Chunk einen. Die Schemas von TimescaleDB (`_timescaledb_internal` usw.) behalten das Standardrecht `USAGE` für `PUBLIC`; ein Entzug legt alle Abfragen lahm (geprüft).
- Lesen über den View: Der View läuft mit den Rechten von `monteis_ts` (kein `security_invoker`). Er braucht deshalb keinen Grant von `core` auf die Tabelle, erbt aber auch nicht die RLS von `sensor_parameter` und wiederholt die Leseregel mit `can_access_sensor` selbst. Die Funktionen lesen die transaktionslokalen Settings, die `RlsConnectionProvider` setzt, also den Kontext des Aufrufers.
- Gegenüber heute schliesst das eine Lücke: Heute hat `core_app` über die Default Privileges `SELECT` auf die Foreign Table `raw_sensor_reading` und kann den View umgehen (für `security_invoker` ist das sogar nötig). Neu hat `core` keinen Weg an `sensor_reading_secured` vorbei.
- Jeder spätere Continuous Aggregate bekommt über die Default Privileges ebenfalls Rechte für `core` und braucht deshalb ein `REVOKE` und einen eigenen gefilterten View (geprüft: ohne `REVOKE` liest `core` ihn ungefiltert).

## Phasen

Pfade relativ zu `lg-monteis/`; `core/.../` steht für `core/src/main/java/ch/swisstopo/monteis/core/`, `pipeline/.../` für `pipeline/src/main/java/ch/swisstopo/monteis/pipeline/`. Neue Variablennamen: `DB_NAME` (Wert `monteis`), `DB_FLYWAY_USER/PWD` (Rolle `monteis_ts`), `CORE_DB_USER/PWD` (`core`), `PIPELINE_DB_USER/PWD` (`pipeline`), `CORE_DB_JDBC_URL` (prod).

### A1 — Baseline

- [ ] **A1.1** `db/schema/V1__baseline.sql` — Baseline wie unter „Erstellung" beschrieben schreiben, inklusive `sensor_parameter.deleted_at`, partiellem Unique-Index, ohne RLS auf `sensor_reading` und mit dem gefilterten View `sensor_reading_secured` (Filter `deleted_at IS NULL` und `can_access_sensor`, mit `security_barrier`). *Fertig:* Flyway wendet sie als `monteis_ts` fehlerfrei auf eine leere Datenbank an; das Ergebnis enthält kein FDW-Objekt; `ALTER TABLE sensor_reading SET (timescaledb.compress)` und ein Continuous Aggregate auf `sensor_reading` lassen sich anlegen (Probe, nicht Teil der Baseline); ein Objektvergleich (Tabellen und Spalten, Constraints inklusive `CHECK`, Funktionen, Policies, Indizes, Enums, Grants) mit einem frischen Setup auf heutigem Stand zeigt nur die gewollten Unterschiede. Migrationen, die bis zum Merge noch unter `db/meta/schema` oder `db/timescale/schema` hinzukommen, werden in die Baseline nachgezogen. Konkret merged MON-245 vor MON-250: die Tabellen `experiment_recipient_list` und `experiment_recipient` samt ihren sechs RLS-Policies gehören in die Baseline. Die Migration auf dem MON-245-Branch heisst heute `V25__create_experiment_recipients.sql` und kollidiert mit V25 aus MON-235 auf `main`; sie muss vor dem Merge von MON-245 umnummeriert werden (V27). *Stand 2026-12-01:* Baseline ohne MON-245 geschrieben und geprüft (Flyway-Lauf als `monteis_ts`, kein FDW-Objekt, Probe für Kompression und Continuous Aggregate, Objektvergleich mit dem Stand V26/V4 zeigt nur die gewollten Unterschiede). Offen bis zum Merge von MON-245: `experiment_recipient_list` und `experiment_recipient` samt Policies nachziehen und den Objektvergleich wiederholen.
- [x] **A1.2** `db/archive/meta`, `db/archive/timescale`, `db/seed` — alle Migrationen aus `db/meta/schema` und `db/timescale/schema` nach `db/archive` verschieben; die Seeds aus `db/meta/seed` und `db/timescale/seed` wie unter „Erstellung" beschrieben nach `db/seed` verschieben und zusammenführen, statt sie zu löschen. Dabei werden die FDW-Kommentare des Timescale-Seeds umgeschrieben: die `sensor_parameter_id`-Werte müssen zu den `sensor_parameter`-Zeilen weiter oben in derselben Datei passen; `ANALYZE sensor_reading` bleibt, weil eine Hypertable ohne Statistik schlecht geplant wird. Das separate `TRUNCATE TABLE sensor_reading;` bleibt. *Fertig:* `db/schema` enthält nur `V1__baseline.sql`, `db/seed` nur `R__seed_dev_data.sql`; `db/seed` enthält kein FDW und kein `postgres_fdw`; keine Flyway-Location zeigt auf `db/archive`.

### A2 — Lokales Setup

- [x] **A2.1** `docker/dataset-init/init.sql` (ersetzt `docker/dataset-meta/init_meta.sql` und `docker/dataset-tsdb/init_tsdb.sql`) — `CREATE EXTENSION timescaledb` (die TimescaleDB-Schemas behalten `USAGE` für `PUBLIC`, siehe Rollen und Rechte); Rollen `monteis_ts`, `core`, `pipeline` (lokale Dev-Passwörter wie heute); die vom Image über `POSTGRES_DB=monteis` angelegte Datenbank geht mit `ALTER DATABASE monteis OWNER TO monteis_ts` an `monteis_ts` und damit auch `public`; `USAGE` für `core` und `pipeline`; Default Privileges von `monteis_ts` an `core`: `SELECT, INSERT, UPDATE, DELETE` auf Tabellen, `USAGE, SELECT` auf Sequenzen; nichts davon für `pipeline`; keine FDW-Grants, kein Server, kein User Mapping. *Fertig:* beide alten Init-Ordner sind gelöscht; `\l monteis` und `\dn` zeigen `monteis_ts` als Owner der Datenbank und von `public`, `\dn` kein weiteres Schema ausser denen von TimescaleDB; `\ddp` zeigt keine Default Privileges für `pipeline`.
- [x] **A2.2** `docker/compose.yml` — die Meta-Tabellen ziehen in die TimescaleDB: `ts_db` und `flyway-timescale` bleiben mit `profiles: [ core, pipeline ]`, `metadata_db` und `flyway-metadata` werden entfernt. `ts_db` initialisiert mit `docker/dataset-init` statt `docker/dataset-tsdb`, lauscht auf Port 5432 (heute 5433, A3 setzt das voraus) und nimmt `DB_NAME`; `flyway-timescale` mountet `db/schema` und `db/seed` statt `db/timescale/*`, läuft mit `DB_FLYWAY_USER/PWD`, ohne `-placeholders.fdw_read_user`, und nimmt die Locations aus `FLYWAY_LOCATIONS` (Standard: beide); ein eigenes Flyway-Schema für die Pipeline gibt es nicht. *Fertig:* `docker compose --profile core --profile pipeline up` startet auf leerem Volume genau eine Datenbank und einen Flyway-Lauf, mit Seed-Daten; mit `FLYWAY_LOCATIONS` nur auf `db/schema` ohne.
- [x] **A2.3** `docker/Makefile` — alle Ziele behalten ihre Namen (`core`, `pipeline-empty`, `pipeline-seeded`, `all-empty`, `all-seeded`, `down`, `logs`); nur `TS_FLYWAY_LOCATIONS` wird zu `FLYWAY_LOCATIONS`. *Fertig:* kein `TS_`/`META_`/`FDW_` mehr im Makefile; `make all-seeded` startet die eine Datenbank mit Seed-Daten, `make all-empty` ohne; `make pipeline-seeded`, `make pipeline-empty` und `make core` starten jeweils dieselbe eine Datenbank.
- [x] **A2.4** `docker/.env.example.local` — auf die neuen Variablennamen umstellen; `TS_*`, `META_*`, `FDW_*`, `CORE_APP_META_DB_*`, `PIPELINE_APP_TS_DB_*` entfernen. *Fertig:* die Datei enthält keines dieser Präfixe mehr.
- [x] **A2.5** `db/README.md` — Rollen `fdw_user`, `ts_flyway`, `core_flyway`, `core_app`, `pipeline_app` streichen; `monteis_ts`, `core`, `pipeline` und die Rechtematrix dieses Plans dokumentieren; Hinweis „Datenbank startet leer, `db/seed` nur lokal und in Tests". *Fertig:* README beschreibt nur die neue Struktur `db/schema` + `db/seed` (nur lokal und in Tests) + `db/archive`.

### A3 — Applikations-Konfiguration

- [x] **A3.1** `core/src/main/resources/application-dev.properties`, `application-prod.properties` — Datasource auf `${DB_NAME}` bzw. `${CORE_DB_JDBC_URL}` und `CORE_DB_USER/PWD`. *Fertig:* kein `META_` mehr in beiden Dateien; Core startet lokal gegen die eine Datenbank.
- [x] **A3.2** `pipeline/src/main/resources/application-dev.properties` — `localhost:5433/${TS_DB_NAME}` → `localhost:5432/${DB_NAME}`, `PIPELINE_DB_USER/PWD`. *Fertig:* Pipeline schreibt lokal in dieselbe Datenbank wie Core, als Rolle `pipeline`.

### A4 — jOOQ-Codegen und Lesepfade

- [x] **A4.1** `core/pom.xml` — ein TimescaleDB-Container mit `docker/dataset-init/init.sql` statt zwei Containern auf `Network.SHARED`; eine Flyway-Execution auf `db/schema` (Execution `flyway-migrate-timescale` und Placeholder `fdw_read_user` entfallen); `forcedType` von `sensors.unit` auf `sensor_parameter.unit` korrigieren; `<inputSchema>public</inputSchema>`, damit der Codegen gegen die TimescaleDB nicht auch deren interne Schemas (`_timescaledb_catalog`, `_timescaledb_internal` …) generiert; dazu ein `<excludeSql>`, das alle Funktionen einer Extension ausschliesst, weil TimescaleDB seine API-Funktionen (`show_chunks`, `time_bucket` …) in `public` anlegt. *Fertig:* Codegen erzeugt `SensorReadingSecured` (View), `SensorReading` und `RangeCategory`, aber nicht `RawSensorReading` und keine Klassen ausserhalb von `public`; `SENSOR_READING_SECURED.STATUS` hat den Typ `RangeCategory`, `SENSOR_PARAMETER.UNIT` den Typ `Unit`.
- [x] **A4.2** `pipeline/pom.xml` — Testcontainer mit dem neuen Init, Flyway auf `db/schema` ohne Placeholder, `<includes>sensor_reading|range_category</includes>` im jOOQ-Codegen. *Fertig:* die Pipeline generiert nur diese beiden Objekte.
- [x] **A4.3** `core/.../modules/measurement/jooq/MeasurementQueryRepository.java` — liest weiter `SENSOR_READING_SECURED` (jetzt lokal); `DSL.inline(...)` für `from`/`to`/IDs durch Bind-Werte ersetzen; `status` als `RangeCategory` statt `String` lesen; die FDW-Kommentare (Trend, IN-Liste, Inline) an das lokale Lesen anpassen; die beiden Kommentare, die auf alte Migrationen zeigen, verweisen auf `V1__baseline.sql`: der Kommentar zum `das_key` des letzten Messwerts über `LATEST_READINGS` („see db/meta/schema/V14"; nach MON-245 in `LatestReadingProjections`, siehe A4.8) und der Kommentar zur Verknüpfung über `sensor_parameter_id` in `findChartData` („see db/meta/schema/V13"); dort entfällt auch der Hinweis „INLINE from and to in order to bypass string conversion via fdw". *Fertig:* kein `DSL.inline` mehr für Pushdown, kein Bezug auf `db/meta/` oder FDW in der Datei.
- [x] **A4.4** `core/.../modules/measurement/jooq/SensorDetailProjection.java` — `status` als Enum. *Fertig:* kein `String.class` mehr für `status`.
- [x] **A4.5** `core/.../modules/overview/jooq/OverviewQueryRepository.java` — liest weiter `SENSOR_READING_SECURED`; `status` als Enum (Filter auf den Join mit `SENSOR_PARAMETER` siehe A5.2, Umbau der Abfrage siehe A4.9). *Fertig:* kein `String` mehr für `status`.
- [ ] **A4.6** `core/src/test/java/ch/swisstopo/monteis/core/modules/measurement/jooq/MeasurementQueryRepositoryIT.java` — läuft gegen den lokalen View; der Test `should_not_leak_readings_of_invisible_sensors_through_the_secured_view` bleibt unverändert erhalten. *Fertig:* IT grün.
- [x] **A4.7** `core/.../modules/measurement/jooq/JooqMeasurementCsvExportQueryRepository.java` (CSV-Export der Messwerttabelle, MON-95) — `MEASUREMENT_STATUS` als `RangeCategory` statt `Field<String>` lesen und die Abbildung auf `MeasurementStatus` (`fromDbValue`) entsprechend anpassen. *Fertig:* kein `String`-Feld mehr für `status`; `JooqMeasurementCsvExportQueryRepositoryIT` grün.
- [ ] **A4.8** Lesepfade aus MON-245: `core/.../modules/measurement/jooq/LatestReadingProjections.java` (enthält nach MON-245 `LATEST_READINGS` und `DAS_KEY` aus `MeasurementQueryRepository`, samt dem Kommentar „see db/meta/schema/V14") und `core/.../modules/notification/jooq/NotifyingParameterQueryRepository.java` (Benachrichtigungsübersicht) — `status` als `RangeCategory` statt `String` lesen; der V14-Kommentar verweist auf `V1__baseline.sql`. *Fertig:* kein Bezug auf `db/meta/` in beiden Klassen; `NotifyingParameterQueryRepositoryIT` grün.
- [ ] **A4.9** `core/.../modules/overview/jooq/OverviewQueryRepository.java` (`fetchRecentMetrics`) — die Abfrage `ORDER BY timestamp DESC LIMIT n` über alle sichtbaren Messwerte durchsucht die ganze Tabelle, wenn ein Benutzer keine oder kaum aktuelle Messwerte sieht (gemessen: 6–9 s bei 20 Mio. Zeilen, siehe [db-migration-performance.md](db-migration-performance.md)). Umbau auf eine begrenzte Form: pro sichtbarem Parameter `LIMIT n` über `sensor_reading_sensor_parameter_time_idx` (LATERAL) und danach zusammenführen, oder ein Zeitfenster. *Fertig:* `EXPLAIN ANALYZE` für einen Benutzer ohne sichtbare Messwerte bleibt bei 20 Mio. Zeilen im Millisekundenbereich; `OverviewQueryRepositoryIT` grün. *Stand 2026-12-01:* umgebaut auf LATERAL je sichtbarem Parameter; lokal auf den Seed-Daten (525 000 Zeilen) wird für einen Benutzer ohne sichtbare Messwerte kein Chunk gelesen. Offen: Messung bei 20 Mio. Zeilen und `OverviewQueryRepositoryIT` (braucht A6).

### A5 — Soft-Delete von Sensor-Parametern

- [ ] **A5.1** `core/.../modules/sensor/jooq/JooqSensorRepository.java` — `update` ermittelt `idsToRemove` nur aus Parametern mit `deleted_at IS NULL` und setzt für sie `deleted_at = now()` statt `deleteFrom(SENSOR_PARAMETER)`; es liefert die entfernten Parameter (Zustand vor dem Update) zurück. Eine mitgeschickte ID eines soft-gelöschten Parameters belebt ihn nicht wieder. *Fertig:* IT zeigt: nach dem Entfernen existiert die Zeile mit gesetztem `deleted_at`, ein erneutes Speichern ändert `deleted_at` nicht, und ein neuer Parameter mit demselben Alias am selben Sensor lässt sich anlegen.
- [ ] **A5.2** `core/.../modules/sensor/jooq/JooqSensorRepository.java` (alle `find*`/`streamAllSensors`), `JooqSensorParameterRowQueryRepository.java`, `SensorRecordProjections.java`, `JooqSensorCsvExportQueryRepository.java`, `core/.../modules/measurement/jooq/MeasurementQueryRepository.java`, `SensorDetailProjection.java`, `JooqMeasurementCsvExportQueryRepository.java`, `LatestReadingProjections.java`, `core/.../modules/notification/jooq/NotifyingParameterQueryRepository.java`, `core/.../modules/overview/jooq/OverviewQueryRepository.java` — jeder Lesezugriff auf `SENSOR_PARAMETER` filtert `deleted_at IS NULL`. Damit überspringt auch `SensorService.republishAllActiveParameterConfigs` gelöschte Parameter. *Fertig:* je Lesepfad ein IT, der einen soft-gelöschten Parameter nicht liefert; kein Zugriff auf `SENSOR_PARAMETER` in `core` ohne diesen Filter.
  Hinweise zu A5:
- Der Filter sitzt im Code und nicht in der Policy `sensor_parameter_read`: PostgreSQL prüft bei einem `UPDATE`, das die Tabelle liest (`WHERE id = ?`), die neue Zeile auch gegen die SELECT-Policy. Ein `SET deleted_at = now()` würde dann mit „new row violates row-level security policy" abgewiesen. Für die Messwerte filtert der View `sensor_reading_secured` selbst (`deleted_at IS NULL`); das geht, weil der View nur gelesen wird.
- Kein Tombstone, keine Cache-Eviction: Solange kein Parameter hart gelöscht wird, kann eine ID im Pipeline-Cache den FK nicht verletzen. Die Pipeline schreibt Messwerte eines soft-gelöschten Parameters weiter mit seiner ID; das ist gewollt, `core` sieht sie nicht, und das Folgeticket setzt sie bei der Bereinigung auf `NULL`. Tombstone und Eviction sind Voraussetzung für das harte Löschen und kommen deshalb mit dem Folgeticket.
- Das UI ändert sich nicht: Der Button „Entfernen" bleibt, nur das Backend löscht soft.

### A6 — Test-Verdrahtung

- [ ] **A6.1** `core/src/test/java/ch/swisstopo/monteis/core/itconfig/TestcontainersConfiguration.java` — ein TimescaleDB-Container mit dem neuen Init, ein Flyway-Lauf auf `db/schema` und `db/seed`, ohne den Netzwerk-Alias für FDW (`withNetworkAliases(...)`) und ohne Placeholder `fdw_read_user`. *Fertig:* Core-ITs starten genau einen Datenbank-Container mit Seed-Daten.
- [ ] **A6.2** `pipeline/src/test/java/ch/swisstopo/monteis/pipeline/ITConfiguration/TestcontainersConfiguration.java` — ein Container mit dem neuen Init, Flyway wie heute nur auf `db/schema` (ohne Seed), ohne den Netzwerk-Alias für FDW (`withNetworkAliases(...)`) und ohne Placeholder `fdw_read_user`. *Fertig:* Pipeline-ITs grün gegen die Baseline.
- [ ] **A6.3** `core/src/test/java/ch/swisstopo/monteis/core/itconfig/SeedData.java`, `MeasurementQueryRepositoryIT.java`, `RowLevelSecurityIT.java` — keine neuen Testdaten-Skripte: `SeedData`, `PrivilegeLevel` und die ITs, die auf den Seed-Daten aufbauen (`MeasurementQueryRepositoryIT`, `OverviewQueryRepositoryIT`, `RowLevelSecurityIT`, `ExperimentDocumentServiceIT`, `SensorDocumentServiceIT`, `JooqSensorDocumentRepositoryIT`, `JooqSensorRepositoryAccessIT`, `JooqSensorRepositoryIT`), laufen auf dem zusammengeführten Seed weiter; die Kommentare in diesen drei Dateien, die auf `db/meta/seed` bzw. `db/timescale/seed` zeigen, zeigen auf `db/seed`. *Fertig:* diese ITs grün; im Core-Testbaum verweist nichts mehr auf die alten Seed-Ordner.
- [ ] **A6.4** `core/src/test/java/ch/swisstopo/monteis/core/E2ECoreApplication.java`, `webapp/playwright.config.ts`, `webapp/e2e/support/experiments.ts`, `webapp/e2e/support/organisation-table.ts`, `webapp/e2e/auth/role-concept.spec.ts` — ein Container; die Seed-Daten aus `db/seed` kommen wie heute über die Core-`TestcontainersConfiguration` (A6.1); den Kommentar „Booting 2x Postgres" in `playwright.config.ts` anpassen; die Kommentare der drei E2E-Dateien zeigen auf `db/seed/R__seed_dev_data.sql`. *Fertig:* Playwright-Lauf lokal grün; nichts unter `webapp/` verweist auf `db/meta/seed` oder `db/timescale/seed`.
- [ ] **A6.5** `core/src/main/resources/application-test.properties`, `application-e2e-test.properties`, `pipeline/src/main/resources/application-test.properties` — `meta.db.name`, `ts.db.name`, `meta.flyway.user.*`, `ts.flyway.user.*`, `fdw.read.user` durch `db.name` und `db.flyway.user.*` ersetzen; Datasource-Variablen wie A3. *Fertig:* kein `META_`, `TS_`, `FDW_` oder `fdw` mehr in diesen Dateien.

### A7 — CI, Image und Dokumentation

- [ ] **A7.1** `.github/workflows/pr-gate.yml` — `TS_*`, `META_*`, `FDW_READ_USER`, `CORE_APP_META_DB_*`, `PIPELINE_APP_TS_DB_*` auf die neuen Namen umstellen (Repository-Variablen entsprechend anlegen); `POSTGRES_DB_IMAGE` und alle Schritte „Load Postgres Docker Cache" (Warmup und Test-/E2E-Jobs) entfernen, ebenso in `.github/workflows/sonar-main-scan.yml`; das reine Postgres-Image brauchte nur der Meta-Container, der mit A4.1 und A6.1 entfällt. Die Caches für `TIMESCALE_DB_IMAGE` und `TEST_CONTAINER_IMAGE` bleiben. *Fertig:* PR-Gate und Sonar-Scan auf `main` grün, keine alten Variablen und kein `POSTGRES_DB_IMAGE` in beiden Workflows.
- [ ] **A7.2** `docker/migration/Dockerfile` — eine Location: `COPY db/schema /flyway/sql/schema`; das Image kopiert `db/seed` nie; Kommentare anpassen (heute `db/*/seed`). *Fertig:* das Image enthält nur `V1__baseline.sql` und nichts aus `db/seed`. Der Pfad im Image ändert sich auf `/flyway/sql/schema`; der Migrations-Job im Cluster muss mitziehen (siehe Hinweis Infrastruktur).
- [ ] **A7.3** `.github/workflows/build-and-release-migration.yml` — Pfadfilter und `change_path` auf `db/schema/**` und `docker/migration/Dockerfile`; `db/seed` bleibt ausserhalb, Kommentare entsprechend. *Fertig:* eine Änderung unter `db/schema` löst den Build aus, eine unter `db/seed` oder `db/archive` nicht.
- [ ] **A7.4** `core/.../infrastructure/observability/QueryTimingListener.java` und `QueryTimingListenerTest.java` — FDW-Kommentare an das lokale Streaming anpassen. *Fertig:* kein „FDW" mehr in beiden Dateien.
- [ ] **A7.5** `documentation/architecture/src/05_building_block_view.adoc`, `06_runtime_view.adoc`, `08_concepts.adoc`, `09_architecture_decisions.adoc` (neue ADR „DB-Fusion, gefilterter View statt RLS auf der Hypertable" mit dem Performance-Ergebnis aus T6 und dem Hinweis, dass jeder spätere Continuous Aggregate ein `REVOKE` und einen eigenen gefilterten View braucht), `documentation/architecture/images/overview.puml`, `erd-metadata.puml`, `core-api.puml`, `downsampling-sequence.puml` und die eingecheckten Renderings `overview.svg` und `core-api.svg`; dazu `documentation/architecture/images/erd-relational.svg`, `deploy-aws-resources.drawio.svg`, `overview-1.svg` und `seq-downsampling.svg` (neu zeichnen bzw. neu exportieren, wo sie FDW, zwei Datenbanken oder alte Rollen zeigen) sowie `documentation/architecture/arc42-monteis.html` und `arc42-monteis.pdf` (beide aus den aktualisierten `.adoc`-Dateien neu erzeugen, mit den Befehlen aus `documentation/architecture/README.md`). *Fertig:* nach dem Neu-Rendern enthält `documentation/` keinen Bezug mehr auf FDW oder zwei Datenbanken.

## Tests

Die Tests laufen gegen einen Testcontainer mit der Baseline (A6). Testpfade relativ zu `core/src/test/java/ch/swisstopo/monteis/core/` bzw. `pipeline/src/test/java/ch/swisstopo/monteis/pipeline/`.

- [ ] **T1 RLS-Kontexte** — `infrastructure/security/RowLevelSecurityIT.java`, `infrastructure/jooq/RlsConnectionProviderTest.java`, `architecture/RowLevelSecurityTransactionTest.java`: verschiedene Keycloak-Gruppen- bzw. Experimentkontexte über denselben DB-User `core` sehen nur ihre Messwerte; ein ungesetzter Kontext sieht keine; ein Kontextwechsel überträgt keine Rechte auf die nächste Anfrage. *Fertig:* alle drei Tests grün gegen `sensor_reading_secured`.
- [ ] **T2 Rechte positiv und negativ** — neu `infrastructure/security/DatabasePermissionsIT.java` (Core-Testbaum), ein Java-IT mit eigenen Prüfungen, läuft lokal und in CI: `core` hat CRUD auf Meta- und `jv_*`-Tabellen (inklusive `experiment_recipient_list` und `experiment_recipient` aus MON-245) und `USAGE, SELECT` auf deren Sequenzen; `core` hat keinen Zugriff auf `sensor_reading` und keinen auf einen Chunk `_timescaledb_internal._hyper_*`, nur SELECT auf `sensor_reading_secured` und kann darüber nicht schreiben; `pipeline` hat CRUD auf `sensor_reading`, aber keinen Zugriff auf Meta- und `jv_*`-Tabellen und auf `sensor_reading_secured`; keine Rolle ist Mitglied von `pg_read_all_data`/`pg_write_all_data`. Dazu der View: ohne Kontext liefert er nichts; mit Kontext genau die Messwerte, deren Parameter `core` über `sensor_parameter` sieht (Vergleich View gegen Policy `sensor_parameter_read`, damit beide Regeln nicht auseinanderlaufen); Messwerte mit `sensor_parameter_id = NULL` und soft-gelöschter Parameter nie. *Fertig:* IT grün; er schlägt fehl, sobald ein Grant driftet oder View und Policy verschieden filtern.
- [ ] **T3 Soft-Delete und FK** — neu `modules/sensor/jooq/SensorParameterDeletionIT.java`: als `core` einen Parameter mit Messwerten über `update` entfernen; die Zeile bleibt mit `deleted_at`, der Parameter und seine Messwerte sind für `core` unsichtbar; ein Messwert mit seiner ID wird als `pipeline` weiterhin angenommen. FK auf DB-Ebene (Grundlage für das Folgeticket): eine unbekannte Nicht-NULL-ID wird mit `23503` abgewiesen, `NULL` wird angenommen. *Fertig:* IT grün.
- [ ] **T4 Pipeline ohne Benutzerkontext** — `persistence/SensorReadingRepositoryIT.java`: Upsert (`ON CONFLICT DO UPDATE`), `UPDATE … FROM (VALUES …)` und die Reprocessing-Selects laufen als `pipeline`. Auf `sensor_reading` gibt es keine RLS; geprüft wird, dass die FK-Prüfung gegen `sensor_parameter` gelingt, obwohl `pipeline` dort keinen Grant hat und die Tabelle RLS trägt. *Fertig:* IT grün als Rolle `pipeline`, nicht als Superuser.
- [ ] **T5 Bestehende ITs** — `modules/measurement/jooq/MeasurementQueryRepositoryIT.java`, `modules/measurement/jooq/JooqMeasurementCsvExportQueryRepositoryIT.java`, `modules/notification/jooq/NotifyingParameterQueryRepositoryIT.java`, `modules/overview/jooq/OverviewQueryRepositoryIT.java`, `infrastructure/security/RowLevelSecurityIT.java` laufen gegen den lokalen View; der Leak-Test aus A4.6 bleibt erhalten. *Fertig:* alle grün, Spalten-Mapping (`das_key`, `status` als Enum) geprüft.
- [ ] **T6 `security_barrier` an/aus auf 3 Monaten Daten** — nach A4, mit den echten jOOQ-Abfragen: ein lokaler Bestand über 3 Monate im erwarteten Volumen (rund 180 Mio. Zeilen, per `generate_series` erzeugt; das Skript liegt dem Ergebnis bei und ist keine Flyway-Location). Gemessen werden die drei Lesepfade: Messwerttabelle mit letztem Messwert je Parameter (`MeasurementQueryRepository`, `LATEST_READINGS` in `LatestReadingProjections`), Range-Scan `findChartData` und Overview `ORDER BY timestamp DESC LIMIT n` (`OverviewQueryRepository`), je für einen Benutzer mit allen Experimenten, mit einem Experiment und ohne sichtbare Messwerte, einmal mit und einmal ohne `security_barrier`. Umschalten ohne Neuaufbau als `monteis_ts`: `ALTER VIEW sensor_reading_secured SET (security_barrier = false)` bzw. `true`; je Abfrage mehrere Läufe (kalt und warm, Median), `EXPLAIN (ANALYZE, BUFFERS)` liegt dem Ergebnis bei. Die Messung entscheidet: Bleibt `security_barrier` an, werden die Lesepfade mit `ORDER BY … LIMIT` so umgebaut, dass das Limit je Parameter in der Unterabfrage sitzt (zusammen mit A4.9), bis sie auch bei 3 Monaten im Millisekundenbereich liegen; wird es ausgeschaltet, geschieht das über eine neue Migration `V2__…` (die Baseline wird nach dem ersten Rollout nicht mehr geändert), und der Risiko-Eintrag „Leak über Bedingungen des Aufrufers" kommt zurück. *Fertig:* Tabelle mit/ohne `security_barrier` für alle drei Lesepfade und Benutzer steht in der ADR (A7.5), samt Entscheid und Begründung.

## Umstellung AWS

Koordinierte Umstellung von `dev`, der heute einzigen Umgebung; kommen weitere Umgebungen dazu, gilt derselbe Ablauf je Umgebung. Nichts aus den alten AWS-Datenbanken wird übernommen, auch nicht als Kopie zum Debuggen.

1. Bis zur Umstellung läuft die heutige App-Version unverändert auf dem alten Setup. Die neue Version und die Baseline werden vorher nicht auf AWS ausgerollt. Der Merge nach `main` baut und pusht die Images von `core`, `pipeline` und `migration` automatisch nach ECR; deren Rollout in den Cluster steuern `lg-monteis-k8s` und `lg-monteis-gitops`. Dort werden die neuen Image-Tags erst zur Umstellung eingetragen; bis dahin läuft im Cluster die alte Version.
2. Das Infra-Team stellt je Umgebung eine leere Datenbank mit den drei Rollen bereit und bestätigt das.
3. Die alte App (Core und Pipeline) wird gestoppt. `internal-sensor-config` wird neu angelegt (leer), und die Consumer-Offsets der Pipeline auf `internal-normalized` werden auf `latest` gesetzt.
4. Das neue Migration-Image führt Flyway gegen die leere Datenbank aus.
5. Scheitert die Baseline, startet wieder die alte App auf dem alten Setup; Core veröffentlicht die Konfigurationen über den bestehenden Republish-Endpunkt (`SensorController`) neu. Der nächste Versuch läuft auf einer frisch geleerten Datenbank, ohne Reparatur vor Ort.
6. Erst nach erfolgreicher Baseline starten die neuen Versionen von Core und Pipeline; damit ist die Umstellung abgeschlossen. Messwerte, die eintreffen, bevor Sensoren neu angelegt sind, werden mit `sensor_parameter_id = NULL` gespeichert; der Backfill ordnet sie zu, sobald ein Parameter mit demselben DAS-Key existiert.

## Hinweis Infrastruktur

Änderungen an Infrastruktur und AWS sind Sache des Infra-Teams und nicht Teil dieses Plans. Die App erwartet je Umgebung: eine leere PostgreSQL-18-Datenbank `monteis` mit TimescaleDB, Owner `monteis_ts`, mit nur dem Schema `public`; die Rollen `monteis_ts` (Owner, Flyway), `core` und `pipeline`, keine davon Mitglied von `pg_read_all_data` oder `pg_write_all_data`; dieselben Default Privileges von `monteis_ts` an `core` wie in `docker/dataset-init/init.sql`, also `SELECT, INSERT, UPDATE, DELETE` auf Tabellen und `USAGE, SELECT` auf Sequenzen, und keine für `pipeline`; die Schemas von TimescaleDB behalten ihr Standardrecht `USAGE` für `PUBLIC` (nicht entziehen, sonst scheitern alle Abfragen); die neuen Variablennamen aus A3; für die Pipeline gibt es kein `application-prod.properties`, ihre Datasource wird in AWS ausserhalb dieses Repos gesetzt und zeigt künftig auf dieselbe Datenbank `monteis` wie Core, als Rolle `pipeline` mit `PIPELINE_DB_USER/PWD` statt `PIPELINE_APP_TS_DB_*`; ein Migration-Image mit nur einer Location (A7.2). Der Migrations-Job in `lg-monteis-k8s`/`lg-monteis-gitops` wird darauf umgestellt: statt zwei Läufen gegen Meta-DB und TimescaleDB mit den Locations `/flyway/sql/meta` bzw. `/flyway/sql/ts` ein einziger Lauf gegen `monteis` als `monteis_ts` mit `FLYWAY_LOCATIONS=filesystem:/flyway/sql/schema` (die heutigen Job-Werte stehen nicht in diesem Repo, nur der Hinweis im `docker/migration/Dockerfile`, dass der Job `FLYWAY_URL`, `FLYWAY_USER`, `FLYWAY_PASSWORD` und `FLYWAY_LOCATIONS` setzt). Dass RDS entfällt und die Keycloak-Datenbank in denselben Postgres-Cluster zieht, entscheidet und plant das Infra-Team.

## Abnahme

- [ ] Ein frisches lokales Setup aus leerer Datenbank funktioniert reproduzierbar mit `docker/compose.yml` und `docker/dataset-init/init.sql`.
- [ ] Core und Pipeline laufen gegen dieselbe Datenbank (`core/src/main/resources/application-dev.properties`, `pipeline/src/main/resources/application-dev.properties`).
- [ ] Codegen (`core/pom.xml`, `pipeline/pom.xml`) und CI (`.github/workflows/pr-gate.yml`) sind grün; T1–T5 grün.
- [ ] Die Overview-Abfrage erfüllt das Kriterium aus A4.9: `EXPLAIN ANALYZE` für einen Benutzer ohne sichtbare Messwerte bleibt bei 20 Mio. Zeilen im Millisekundenbereich.
- [ ] In `lg-monteis` gibt es ausserhalb von `db/archive/` und dieser Datei keinen Bezug mehr auf FDW, `db/meta/`, `db/timescale/`, `TS_*`, `META_*`, `FDW_*` oder die Rollen `fdw_user`, `ts_flyway`, `core_flyway`, `core_app`, `pipeline_app`.
- [ ] Der Vergleich mit und ohne `security_barrier` auf 3 Monaten Daten (T6) ist gemessen, der Entscheid steht in der ADR, und die daraus folgende Massnahme (Umbau der Lesepfade oder `V2__…`) ist umgesetzt.
- [ ] Die arc42-Dokumentation unter `documentation/architecture/` ist aktualisiert (A7.5).
- [ ] Die Umstellung auf `dev` ist abgeschlossen (Abschnitt „Umstellung AWS") und mit einem Smoke-Test bestätigt: Core und Pipeline laufen gegen `monteis`, ein neu angelegter Sensor-Parameter erhält Messwerte, und diese sind für einen berechtigten Benutzer in Messwerttabelle und Overview sichtbar, für einen unberechtigten nicht.

## Risiken

- **GRANT-Drift:** Default Privileges gelten pro Ersteller-Rolle; ein vergessener `REVOKE` gibt `core` still Zugriff. Auf `sensor_reading` wiegt das schwer: Ohne RLS auf der Tabelle schützt nur der fehlende Grant, ein Grant öffnet alle Messwerte ungefiltert, auch über die Chunks. Dasselbe gilt für jeden späteren Continuous Aggregate. Gegenmittel: T2 als Regressionstest, lokal und in CI. Falsche Rechte in AWS deckt dieser Plan nicht ab.
- **Leseregel an zwei Stellen:** Der View `sensor_reading_secured` läuft mit Owner-Rechten und wiederholt die Regel von `sensor_parameter_read` (`can_access_sensor`). Ändert sich die Leseregel für Sensoren, muss der View mitgezogen werden. Gegenmittel: beide nutzen dieselbe Funktion, T2 vergleicht View und Policy.
- **Kosten von `security_barrier`:** Der View `sensor_reading_secured` hat `security_barrier` (anders als heute, V6), weil er mit Owner-Rechten läuft und der einzige Schutz der Messwerte ist; eine Bedingung des Aufrufers sieht damit keine Zeile vor dem Filter. Nicht-leakproof Bedingungen des Aufrufers werden dafür erst nach dem Filter ausgewertet und nicht in die Index-Scans geschoben, was einen Plan verschlechtern kann. Die heutigen Lesepfade filtern nur auf Zeit, Parameter-ID und `das_key`. Vor allem erreicht ein `ORDER BY … LIMIT` des Aufrufers die Hypertable nicht mehr (Vormessung unter „Entschieden": Overview 1 458 ms statt 2 ms bei 5 Mio. Zeilen, wächst mit dem Bestand). Gegenmittel: T6 misst mit und ohne `security_barrier` auf 3 Monaten Daten und entscheidet über Umbau der Lesepfade oder Ausschalten; neue Abfragen auf den View mit `EXPLAIN` prüfen.
- **Veraltete Cache-IDs:** die Pipeline schreibt weiter unter der ID eines soft-gelöschten Parameters. In diesem Ticket unschädlich, weil die Zeile bleibt und der FK erfüllt ist (T3). Vor dem ersten harten Löschen müssen Tombstone und Eviction aus dem Folgeticket ausgerollt sein, sonst scheitern Batches mit `23503`.
- **Vergessener Filter:** ein Lesepfad ohne `deleted_at IS NULL` zeigt gelöschte Parameter wieder an. Gegenmittel: je Lesepfad ein IT (A5.2); die Messwerte bleiben über `sensor_reading_secured` trotzdem unsichtbar.
- **Unsichtbare Messwerte nach dem Löschen:** sie bleiben erhalten, aber `core` sieht sie nicht mehr; legt jemand unter demselben DAS-Key wieder einen Parameter an, erhält dieser die Messwerte ab seiner Anlage; die dazwischen geschriebenen tragen die alte ID und werden erst nach der Bereinigung im Folgeticket zugeordnet. Das ist gewollt und steht in der ADR.
- **Soft-gelöschte Zeilen wachsen an:** bis zum Folgeticket bleiben gelöschte Parameter und ihre Zuordnungen bestehen. Bei der heutigen Löschhäufigkeit unkritisch.
- **Unvollständige Baseline:** eine beim Zusammenfassen vergessene Policy, Funktion oder ein vergessener Index fällt erst spät auf. Gegenmittel: Objektvergleich in A1.1 und T1–T5 auf frischer Baseline.
- **Keine Workload-Isolation mehr:** Ingest und Lesen teilen sich die Ressourcen einer Datenbank; unter hoher Datenrate beobachten.
- **Seed in AWS:** das `TRUNCATE … CASCADE` des Seeds würde Echtdaten löschen. Gegenmittel: das Migration-Image enthält `db/seed` nicht (A7.2), und eine Änderung daran löst keinen Image-Build aus (A7.3).

## Folgeticket: Bereinigung gelöschter Sensor-Parameter – MON-265

Nicht Teil dieses Tickets; hier nur, was MON-265 nach diesem Plan voraussetzt und umfasst:

- **Voraussetzung:** Core veröffentlicht beim Soft-Delete einen Tombstone auf `internal-sensor-config`, und die Pipeline entfernt die ID aus ihrem Cache (Eviction). Erst danach schreibt die Pipeline keine Messwerte mehr unter der ID eines gelöschten Parameters, und ein hartes Löschen kann keine Batches mit `23503` scheitern lassen (siehe Risiken, „Veraltete Cache-IDs").
- **Bereinigung per Cron-Job:** Messwerte soft-gelöschter Parameter auf `sensor_parameter_id = NULL` setzen, damit der Backfill sie einem Parameter mit demselben DAS-Key zuordnen kann, auch die zwischen Soft-Delete und Neuanlage geschriebenen (siehe Zielbild, Backfill); danach die Zeilen in `sensor_parameter` hart löschen. Der FK `ON DELETE SET NULL` aus der Baseline sichert diesen Schritt ab.

