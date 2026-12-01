package ch.swisstopo.monteis.pipeline.ITConfiguration;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.jooq.impl.DSL;

/**
 * Creates {@code sensor_parameter} rows for the ITs. {@code sensor_reading.sensor_parameter_id} is
 * a foreign key, so a reading with a parameter id needs that parameter to exist. The role {@code
 * pipeline} has no access to the metadata tables, so the rows are written as the owner role.
 */
public class SensorParameterFixture {

  private final String jdbcUrl;
  private final String ownerName;
  private final String ownerPwd;

  SensorParameterFixture(String jdbcUrl, String ownerName, String ownerPwd) {
    this.jdbcUrl = jdbcUrl;
    this.ownerName = ownerName;
    this.ownerPwd = ownerPwd;
  }

  /** Inserts a sensor with one parameter and returns the id of the parameter. */
  public UUID create() {
    String alias = "it-" + UUID.randomUUID();
    try (Connection connection = DriverManager.getConnection(jdbcUrl, ownerName, ownerPwd)) {
      return DSL.using(connection)
          .fetchSingle(
              """
              WITH f AS (
                  INSERT INTO formulas (expression) VALUES ('x')
                  ON CONFLICT (expression) DO UPDATE SET expression = EXCLUDED.expression
                  RETURNING id),
              t AS (
                  INSERT INTO sensor_types (name) VALUES ('IT')
                  ON CONFLICT (name) DO UPDATE SET name = EXCLUDED.name
                  RETURNING id),
              s AS (
                  INSERT INTO sensors (name, x, y, z, das_sensor_alias) VALUES (?, 0, 0, 0, ?)
                  RETURNING id)
              INSERT INTO sensor_parameter
                  (sensor_id, name, das_parameter_alias, type_id, unit, formula_id)
              SELECT s.id, 'parameter', 'parameter', t.id, 'SECONDS', f.id FROM s, t, f
              RETURNING id
              """,
              alias,
              alias)
          .get(0, UUID.class);
    } catch (SQLException e) {
      throw new IllegalStateException("Could not create a sensor parameter for the IT", e);
    }
  }
}
