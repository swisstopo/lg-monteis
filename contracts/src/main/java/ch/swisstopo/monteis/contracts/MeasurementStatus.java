package ch.swisstopo.monteis.contracts;

/**
 * Where a reading lies relative to its parameter's alarm limits. The constant names are also the
 * values of the database enum {@code measurement_status}; jOOQ maps that column to this enum by name.
 */
public enum MeasurementStatus {
  TOO_LOW,
  CORRECT,
  TOO_HIGH
}
