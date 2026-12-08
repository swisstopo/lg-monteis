package ch.swisstopo.monteis.core.modules.notification.service;

import ch.swisstopo.monteis.core.modules.experiment.domain.ExperimentRepository;
import ch.swisstopo.monteis.core.modules.notification.query.MonitoredParameterQuery;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.MonitoredParameterResponseDto;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotifyingParameterService {

  private final ExperimentRepository experimentRepository;
  private final MonitoredParameterQuery monitoredParameterQuery;

  public NotifyingParameterService(
      ExperimentRepository experimentRepository, MonitoredParameterQuery monitoredParameterQuery) {
    this.experimentRepository = experimentRepository;
    this.monitoredParameterQuery = monitoredParameterQuery;
  }

  @Transactional(readOnly = true)
  public List<MonitoredParameterResponseDto> findNotifyingParametersOf(UUID experimentId) {
    experimentRepository.requireWritable(experimentId);
    return monitoredParameterQuery.findNotifyingParametersOf(experimentId);
  }
}
