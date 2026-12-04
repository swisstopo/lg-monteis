import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject, resource } from '@angular/core';
import {
  CloselyMonitoredParameterControllerService,
  CloselyMonitoredParameterResponseDto,
  RecipientControllerService,
} from '@core/generated';
import { RecipientsSection } from '@features/notification/recipients-section/recipients-section';
import { closelyMonitoredRecipients } from '@features/notification/recipients-section/recipients-source';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { InlineError } from '@ui/inline-error/inline-error';
import Table from '@ui/table/table';
import { GridOptions } from 'ag-grid-community';
import { firstValueFrom } from 'rxjs';
import { createColumns } from './columns';

@Component({
  selector: 'app-closely-monitored-page',
  imports: [Table, TranslatePipe, InlineError, RecipientsSection],
  providers: [DatePipe],
  templateUrl: './closely-monitored-page.html',
  styleUrl: './closely-monitored-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export default class CloselyMonitoredPage {
  private readonly parameterApi = inject(CloselyMonitoredParameterControllerService);
  private readonly translateService = inject(TranslateService);
  private readonly view = inject(WorkbenchView);

  protected readonly columns = createColumns(inject(DatePipe));

  protected readonly recipientsSource = closelyMonitoredRecipients(
    inject(RecipientControllerService),
  );

  protected readonly gridOptions: GridOptions<CloselyMonitoredParameterResponseDto> = {
    rowSelection: undefined,
  };

  protected readonly parameters = resource({
    loader: () => firstValueFrom(this.parameterApi.findCloselyMonitoredParameters()),
  });

  constructor() {
    effect(() => {
      this.view.title = this.translateService.translate('tab.closelyMonitored')();
    });
  }

  protected getRowId = (row: CloselyMonitoredParameterResponseDto): string => row.sensorParameterId;
}
