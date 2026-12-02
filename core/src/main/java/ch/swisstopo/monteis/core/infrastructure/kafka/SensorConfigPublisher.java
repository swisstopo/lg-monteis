package ch.swisstopo.monteis.core.infrastructure.kafka;

import ch.swisstopo.monteis.contracts.Das;
import ch.swisstopo.monteis.contracts.DasKey;
import ch.swisstopo.monteis.contracts.SensorParameterConfig;
import ch.swisstopo.monteis.core.modules.sensor.domain.AlarmLimits;
import ch.swisstopo.monteis.core.modules.sensor.domain.Sensor;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorParameter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class SensorConfigPublisher {

  private static final Logger log = LoggerFactory.getLogger(SensorConfigPublisher.class);

  private final KafkaTemplate<String, SensorParameterConfig> kafkaTemplate;
  private final String sensorConfigTopic;
  private final Counter failedAfterCommitCounter;

  public SensorConfigPublisher(
      KafkaTemplate<String, SensorParameterConfig> kafkaTemplate,
      @Value("${app.kafka.topics.sensor-config}") String sensorConfigTopic,
      MeterRegistry meterRegistry) {
    this.kafkaTemplate = kafkaTemplate;
    this.sensorConfigTopic = sensorConfigTopic;
    this.failedAfterCommitCounter =
        Counter.builder("core.sensor.config.publish.failures")
            .description(
                "Sensor parameter configs that were saved but could not be sent to the pipeline"
                    + " after the commit")
            .register(meterRegistry);
  }

  /**
   * Publishes the config for a single sensor parameter, keyed by the composite DAS ingest key
   * ({@code <DAS>__<das_sensor_alias>__<das_parameter_alias>}). Published regardless of {@code
   * active} - that flag only filters what the UI fetches, the pipeline still needs to normalize
   * and backfill readings for inactive parameters so their historical/ongoing data stays correct
   * and available whenever an inactive sensor is looked at. Skips only parameters with a blank
   * {@code dasParameterAlias}, since that can't be resolved to a valid Kafka key.
   *
   * <p>Inside a transaction the config is built now and sent only after the commit: the pipeline
   * writes {@code sensor_parameter_id} into {@code sensor_reading}, where it is a foreign key, so
   * it must never learn an id that is not committed yet or that a rollback takes back. A send that
   * fails after the commit is logged and counted, not thrown: the parameter is saved, the caller
   * must not get an error for it, and the configs of the other parameters must still go out. The
   * pipeline then lacks this config until it is published again (republish-config).
   */
  public void publish(Sensor sensor, SensorParameter parameter) {
    String dasParameterAlias = parameter.getDasParameterAlias();
    if (dasParameterAlias == null || dasParameterAlias.isBlank()) {
      return;
    }

    Das das = sensor.getDAS();
    String dasKey = DasKey.compose(das, sensor.getDasSensorAlias(), dasParameterAlias);
    AlarmLimits alarmLimits = parameter.getAlarmLimits();

    SensorParameterConfig config =
        new SensorParameterConfig()
            .das(das)
            .dasSensorAlias(sensor.getDasSensorAlias())
            .dasParameterAlias(dasParameterAlias)
            .sensorParameterId(parameter.getId())
            .formula(parameter.getFormula().getExpression())
            .upperBound(alarmLimits == null ? null : alarmLimits.upper())
            .lowerBound(alarmLimits == null ? null : alarmLimits.lower())
            .version(parameter.getVersion());

    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              try {
                kafkaTemplate.send(sensorConfigTopic, dasKey, config);
              } catch (RuntimeException e) {
                failedAfterCommitCounter.increment();
                log.error(
                    "Sensor parameter {} is saved, but its config for DAS key {} could not be"
                        + " sent to the pipeline. Republish the config.",
                    config.getSensorParameterId(),
                    dasKey,
                    e);
              }
            }
          });
    } else {
      kafkaTemplate.send(sensorConfigTopic, dasKey, config);
    }
  }
}
