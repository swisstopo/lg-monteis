package ch.swisstopo.monteis.core.modules.measurement.jooq;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import ch.swisstopo.monteis.core.jooq.generated.enums.RangeCategory;

/** Maps the database enum {@code range_category} to the contract's {@link MeasurementStatus}. */
public final class MeasurementStatusMapping {

  private MeasurementStatusMapping() {}

  public static MeasurementStatus toMeasurementStatus(RangeCategory status) {
    return status == null ? null : MeasurementStatus.fromDbValue(status.getLiteral());
  }
}
