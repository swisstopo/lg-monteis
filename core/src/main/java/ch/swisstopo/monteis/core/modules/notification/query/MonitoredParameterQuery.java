package ch.swisstopo.monteis.core.modules.notification.query;

import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.MonitoredParameterResponseDto;
import java.util.List;
import java.util.UUID;

public interface MonitoredParameterQuery {

  List<MonitoredParameterResponseDto> findNotifyingParametersOf(UUID experimentId);

  List<MonitoredParameterResponseDto> findCloselyMonitoredParameters();
}
