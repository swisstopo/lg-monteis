package ch.swisstopo.monteis.core.modules.notification.service;

import ch.swisstopo.monteis.core.modules.notification.query.MonitoredParameterQuery;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.MonitoredParameterResponseDto;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CloselyMonitoredParameterService {

  private final MonitoredParameterQuery monitoredParameterQuery;

  public CloselyMonitoredParameterService(MonitoredParameterQuery monitoredParameterQuery) {
    this.monitoredParameterQuery = monitoredParameterQuery;
  }

  @Transactional(readOnly = true)
  public List<MonitoredParameterResponseDto> findCloselyMonitoredParameters() {
    return monitoredParameterQuery.findCloselyMonitoredParameters();
  }
}
