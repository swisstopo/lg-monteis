package ch.swisstopo.monteis.core.modules.sensor.domain;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class SensorFulcrumMetadataTest {
  private static final UUID FULCRUM_ID = UUID.randomUUID();
  private static final Coordinates COORDINATES = new Coordinates(2600000.0, 1200000.0, 500.0);

  @ParameterizedTest
  @ValueSource(ints = {2, 50})
  void should_take_a_name_of_2_to_50_characters(int length) {
    // given
    String name = "a".repeat(length);

    // when
    SensorFulcrumMetadata metadata = new SensorFulcrumMetadata(FULCRUM_ID, name, COORDINATES);

    // then
    assertEquals(name, metadata.name());
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 51})
  void should_reject_a_name_shorter_than_2_or_longer_than_50_characters(int length) {
    assertNameInvalid("a".repeat(length));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"  "})
  void should_reject_a_missing_or_blank_name(String name) {
    assertNameInvalid(name);
  }

  @Test
  void should_reject_an_invalid_name_without_a_fulcrum_id() {
    // when
    ObjectBusinessValidationException exception =
        assertThrows(
            ObjectBusinessValidationException.class,
            () -> new SensorFulcrumMetadata(null, "a", COORDINATES));

    // then
    assertEquals("sensor.fulcrum.nameInvalid", exception.getMessageKey());
  }

  private static void assertNameInvalid(String name) {
    // when
    ObjectBusinessValidationException exception =
        assertThrows(
            ObjectBusinessValidationException.class,
            () -> new SensorFulcrumMetadata(FULCRUM_ID, name, COORDINATES));

    // then
    assertAll(
        () -> assertEquals("sensor.fulcrum.nameInvalid", exception.getMessageKey()),
        () -> assertEquals(FULCRUM_ID.toString(), exception.getParams().get("fulcrumId")));
  }
}
