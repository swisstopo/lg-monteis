import { HttpContext } from '@angular/common/http';
import {
  CloselyMonitoredRecipientControllerService,
  RecipientCandidateDto,
  RecipientControllerService,
} from '@core/generated';
import { map, Observable } from 'rxjs';

export interface RecipientsSource {
  readonly emptyKey: string;
  load(context: HttpContext): Observable<RecipientCandidateDto[]>;
  save(userIds: string[]): Observable<RecipientCandidateDto[]>;
}

export function experimentRecipients(
  api: RecipientControllerService,
  experimentId: string,
): RecipientsSource {
  return {
    emptyKey: 'notification.recipients.empty',
    load: (context) =>
      api
        .findRecipientsOf(experimentId, 'body', false, { context })
        .pipe(map(({ candidates }) => candidates)),
    save: (userIds) =>
      api.replaceRecipientsOf(experimentId, { userIds }).pipe(map(({ candidates }) => candidates)),
  };
}

export function closelyMonitoredRecipients(
  api: CloselyMonitoredRecipientControllerService,
): RecipientsSource {
  return {
    emptyKey: 'notification.closelyMonitored.recipients.empty',
    load: (context) => api.findCloselyMonitoredRecipients('body', false, { context }),
    save: (userIds) => api.replaceCloselyMonitoredRecipients({ userIds }),
  };
}
