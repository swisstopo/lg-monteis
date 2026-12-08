import { DatePipe } from '@angular/common';
import { HttpErrorResponse, HttpStatusCode } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  resource,
} from '@angular/core';
import {
  ExperimentControllerService,
  MonitoredParameterResponseDto,
  NotifyingParameterControllerService,
  RecipientControllerService,
} from '@core/generated';
import { skipGlobalErrorToast } from '@core/http/http-context';
import { RecipientsSection } from '@features/notification/recipients-section/recipients-section';
import { experimentRecipients } from '@features/notification/recipients-section/recipients-source';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { InlineMessage } from '@ui/inline-message/inline-message';
import { SidePanelLayout } from '@ui/side-panel-layout/side-panel-layout';
import Table from '@ui/table/table';
import { GridOptions } from 'ag-grid-community';
import { firstValueFrom } from 'rxjs';
import { createColumns } from './columns';

@Component({
  selector: 'app-notification-page',
  imports: [Table, TranslatePipe, InlineMessage, RecipientsSection, SidePanelLayout],
  providers: [DatePipe],
  templateUrl: './notification-page.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export default class NotificationPage {
  private readonly notifyingParameterApi = inject(NotifyingParameterControllerService);
  private readonly experimentApi = inject(ExperimentControllerService);
  private readonly recipientApi = inject(RecipientControllerService);
  private readonly translateService = inject(TranslateService);
  private readonly view = inject(WorkbenchView);

  readonly experimentId = input.required<string>();

  protected readonly recipientsSource = computed(() =>
    experimentRecipients(this.recipientApi, this.experimentId()),
  );

  protected readonly columns = createColumns(inject(DatePipe));

  protected readonly gridOptions: GridOptions<MonitoredParameterResponseDto> = {
    rowSelection: undefined,
  };

  protected readonly parameters = resource({
    params: () => this.experimentId(),
    loader: ({ params: experimentId }) =>
      firstValueFrom(this.notifyingParameterApi.findNotifyingParametersOf(experimentId)),
  });

  // unknown id => interceptor toast is enough, inline error would repeat it
  protected readonly loadFailed = computed(() => {
    const error = this.parameters.error();
    return (
      !!error && !(error instanceof HttpErrorResponse && error.status === HttpStatusCode.NotFound)
    );
  });

  // findNotifyingParametersOf above already toasts unknown id, 2nd toast would repeat it
  private readonly experiment = resource({
    params: () => this.experimentId(),
    loader: ({ params: experimentId }) =>
      firstValueFrom(
        this.experimentApi.getExperiment(experimentId, 'body', false, {
          context: skipGlobalErrorToast(HttpStatusCode.NotFound),
        }),
      ),
  });

  constructor() {
    effect(() => {
      const name = this.experiment.hasValue() ? (this.experiment.value().name ?? '') : '';
      this.view.title = this.translateService.translate('tab.notification', { name })().trim();
    });
  }

  protected getRowId = (row: MonitoredParameterResponseDto): string => row.parameter.id;
}
