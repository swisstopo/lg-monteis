package ch.swisstopo.monteis.core.modules.notification.service;

import ch.swisstopo.monteis.core.modules.notification.query.CloselyMonitoredParameterQuery;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.CloselyMonitoredParameterResponseDto;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CloselyMonitoredParameterService {

  private final CloselyMonitoredParameterQuery closelyMonitoredParameterQuery;

  public CloselyMonitoredParameterService(
      CloselyMonitoredParameterQuery closelyMonitoredParameterQuery) {
    this.closelyMonitoredParameterQuery = closelyMonitoredParameterQuery;
  }

  @Transactional(readOnly = true)
  public List<CloselyMonitoredParameterResponseDto> findCloselyMonitoredParameters() {
    return closelyMonitoredParameterQuery.findCloselyMonitoredParameters();
  }
}
