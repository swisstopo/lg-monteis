package ch.swisstopo.monteis.core.modules.notification.service;

import ch.swisstopo.monteis.core.modules.notification.query.ParameterAlarmRowQuery;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.ParameterAlarmRowResponseDto;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CloselyMonitoredParameterService {

  private final ParameterAlarmRowQuery parameterAlarmRowQuery;

  public CloselyMonitoredParameterService(ParameterAlarmRowQuery parameterAlarmRowQuery) {
    this.parameterAlarmRowQuery = parameterAlarmRowQuery;
  }

  @Transactional(readOnly = true)
  public List<ParameterAlarmRowResponseDto> findCloselyMonitoredParameters() {
    return parameterAlarmRowQuery.findCloselyMonitoredParameters();
  }
}
