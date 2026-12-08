package ch.swisstopo.monteis.core.modules.notification.query;

import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.ParameterAlarmRowResponseDto;
import java.util.List;
import java.util.UUID;

public interface ParameterAlarmRowQuery {

  List<ParameterAlarmRowResponseDto> findNotifyingParametersOf(UUID experimentId);

  List<ParameterAlarmRowResponseDto> findCloselyMonitoredParameters();
}
