package ch.swisstopo.monteis.core.modules.notification.query;

import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.CloselyMonitoredParameterResponseDto;
import java.util.List;

public interface CloselyMonitoredParameterQuery {

  List<CloselyMonitoredParameterResponseDto> findCloselyMonitoredParameters();
}
