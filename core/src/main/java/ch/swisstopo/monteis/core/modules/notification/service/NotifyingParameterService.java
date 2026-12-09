package ch.swisstopo.monteis.core.modules.notification.service;

import ch.swisstopo.monteis.core.modules.experiment.domain.ExperimentRepository;
import ch.swisstopo.monteis.core.modules.notification.query.ParameterAlarmRowQuery;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.ParameterAlarmRowResponseDto;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotifyingParameterService {

  private final ExperimentRepository experimentRepository;
  private final ParameterAlarmRowQuery parameterAlarmRowQuery;

  public NotifyingParameterService(
      ExperimentRepository experimentRepository, ParameterAlarmRowQuery parameterAlarmRowQuery) {
    this.experimentRepository = experimentRepository;
    this.parameterAlarmRowQuery = parameterAlarmRowQuery;
  }

  @Transactional(readOnly = true)
  public List<ParameterAlarmRowResponseDto> findNotifyingParametersOf(UUID experimentId) {
    experimentRepository.requireWritable(experimentId);
    return parameterAlarmRowQuery.findNotifyingParametersOf(experimentId);
  }
}
