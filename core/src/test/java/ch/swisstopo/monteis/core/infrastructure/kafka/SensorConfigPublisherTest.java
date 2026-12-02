package ch.swisstopo.monteis.core.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import ch.swisstopo.monteis.contracts.Das;
import ch.swisstopo.monteis.contracts.SensorParameterConfig;
import ch.swisstopo.monteis.core.modules.sensor.domain.AlarmLimits;
import ch.swisstopo.monteis.core.modules.sensor.domain.Coordinates;
import ch.swisstopo.monteis.core.modules.sensor.domain.Formula;
import ch.swisstopo.monteis.core.modules.sensor.domain.RangeLimits;
import ch.swisstopo.monteis.core.modules.sensor.domain.Sensor;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorParameter;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorType;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

@ExtendWith(MockitoExtension.class)
class SensorConfigPublisherTest {

  @Mock private KafkaTemplate<String, SensorParameterConfig> kafkaTemplate;

  @Captor private ArgumentCaptor<SensorParameterConfig> configCaptor;

  private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

  private static Sensor sensor() {
    return new Sensor(
        "Test Sensor",
        "BH12-P03",
        Das.SOL_EXPERTS,
        null,
        null,
        new Coordinates(0d, 0d, 0d),
        true,
        null);
  }

  private static SensorParameter parameter(UUID id, boolean active, String dasParameterAlias) {
    Formula formula = new Formula();
    formula.setExpression("x * 2");
    return new SensorParameter(
        id,
        "Temperature",
        dasParameterAlias,
        new SensorType(null, "Other", null),
        Unit.METER,
        formula,
        new AlarmLimits(0.0, 100.0),
        new RangeLimits(-1000.0, 1000.0),
        false,
        null,
        null,
        false,
        null,
        active,
        3);
  }

  @Test
  void should_publish_sensor_parameter_config_keyed_by_composite_das_key() {
    // given
    String topic = "internal-sensor-config";
    SensorConfigPublisher publisher =
        new SensorConfigPublisher(kafkaTemplate, topic, meterRegistry);

    Sensor sensor = sensor();
    UUID parameterId = UUID.randomUUID();
    SensorParameter parameter = parameter(parameterId, true, "temperature");

    // when
    publisher.publish(sensor, parameter);

    // then
    then(kafkaTemplate)
        .should()
        .send(eq(topic), eq("SOL_EXPERTS__BH12-P03__temperature"), configCaptor.capture());
    SensorParameterConfig sentConfig = configCaptor.getValue();
    assertThat(sentConfig.getDas()).isEqualTo(Das.SOL_EXPERTS);
    assertThat(sentConfig.getDasSensorAlias()).isEqualTo("BH12-P03");
    assertThat(sentConfig.getDasParameterAlias()).isEqualTo("temperature");
    assertThat(sentConfig.getSensorParameterId()).isEqualTo(parameterId);
    assertThat(sentConfig.getFormula()).isEqualTo("x * 2");
    assertThat(sentConfig.getUpperBound()).isEqualTo(100.0);
    assertThat(sentConfig.getLowerBound()).isEqualTo(0.0);
    assertThat(sentConfig.getVersion()).isEqualTo(3);
  }

  @Test
  void should_publish_null_bounds_when_parameter_has_no_alarm_limits() {
    // given
    String topic = "internal-sensor-config";
    SensorConfigPublisher publisher =
        new SensorConfigPublisher(kafkaTemplate, topic, meterRegistry);
    SensorParameter parameter = parameter(UUID.randomUUID(), true, "temperature");
    parameter.setAlarmLimits(null);

    // when
    publisher.publish(sensor(), parameter);

    // then
    then(kafkaTemplate)
        .should()
        .send(eq(topic), eq("SOL_EXPERTS__BH12-P03__temperature"), configCaptor.capture());
    assertThat(configCaptor.getValue().getUpperBound()).isNull();
    assertThat(configCaptor.getValue().getLowerBound()).isNull();
  }

  @Test
  void should_publish_inactive_parameter() {
    // given: active only filters what the UI fetches - the pipeline still needs an inactive
    // parameter's config to keep normalizing/backfilling its readings correctly.
    String topic = "internal-sensor-config";
    SensorConfigPublisher publisher =
        new SensorConfigPublisher(kafkaTemplate, topic, meterRegistry);
    UUID parameterId = UUID.randomUUID();
    SensorParameter parameter = parameter(parameterId, false, "temperature");

    // when
    publisher.publish(sensor(), parameter);

    // then
    then(kafkaTemplate)
        .should()
        .send(eq(topic), eq("SOL_EXPERTS__BH12-P03__temperature"), configCaptor.capture());
    assertThat(configCaptor.getValue().getSensorParameterId()).isEqualTo(parameterId);
  }

  @Test
  void should_publish_only_after_the_commit_inside_a_transaction() {
    // given
    String topic = "internal-sensor-config";
    SensorConfigPublisher publisher =
        new SensorConfigPublisher(kafkaTemplate, topic, meterRegistry);
    TransactionSynchronizationManager.initSynchronization();
    try {
      // when
      publisher.publish(sensor(), parameter(UUID.randomUUID(), true, "temperature"));

      // then: nothing leaves core before the commit
      then(kafkaTemplate).should(never()).send(any(), any(), any());

      // when
      TransactionSynchronizationUtils.triggerAfterCommit();

      // then
      then(kafkaTemplate).should().send(eq(topic), eq("SOL_EXPERTS__BH12-P03__temperature"), any());
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  void should_count_a_failed_send_after_the_commit_and_still_send_the_other_configs() {
    // given: the first send fails synchronously, e.g. the broker is unreachable
    String topic = "internal-sensor-config";
    SensorConfigPublisher publisher =
        new SensorConfigPublisher(kafkaTemplate, topic, meterRegistry);
    given(kafkaTemplate.send(eq(topic), any(), any()))
        .willThrow(new IllegalStateException("broker unreachable"))
        .willReturn(null);
    TransactionSynchronizationManager.initSynchronization();
    try {
      publisher.publish(sensor(), parameter(UUID.randomUUID(), true, "temperature"));
      publisher.publish(sensor(), parameter(UUID.randomUUID(), true, "pressure"));

      // when: the commit is through, so the failure must not reach the caller
      TransactionSynchronizationUtils.triggerAfterCommit();
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }

    // then
    then(kafkaTemplate).should(times(2)).send(eq(topic), any(), any());
    then(kafkaTemplate).should().send(eq(topic), eq("SOL_EXPERTS__BH12-P03__pressure"), any());
    assertThat(meterRegistry.counter("core.sensor.config.publish.failures").count()).isEqualTo(1.0);
  }

  @Test
  void should_not_publish_when_the_transaction_is_rolled_back() {
    // given
    SensorConfigPublisher publisher =
        new SensorConfigPublisher(kafkaTemplate, "internal-sensor-config", meterRegistry);
    TransactionSynchronizationManager.initSynchronization();
    try {
      publisher.publish(sensor(), parameter(UUID.randomUUID(), true, "temperature"));

      // when: the transaction ends without a commit
      TransactionSynchronizationUtils.triggerAfterCompletion(
          TransactionSynchronization.STATUS_ROLLED_BACK);
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }

    // then
    then(kafkaTemplate).should(never()).send(any(), any(), any());
  }

  @Test
  void should_not_publish_parameter_with_blank_das_parameter_alias() {
    // given
    SensorConfigPublisher publisher =
        new SensorConfigPublisher(kafkaTemplate, "internal-sensor-config", meterRegistry);
    SensorParameter parameter = parameter(UUID.randomUUID(), true, " ");

    // when
    publisher.publish(sensor(), parameter);

    // then
    then(kafkaTemplate).should(never()).send(any(), any(), any());
  }
}
