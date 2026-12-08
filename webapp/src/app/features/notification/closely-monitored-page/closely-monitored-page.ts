import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject, resource } from '@angular/core';
import {
  CloselyMonitoredParameterControllerService,
  CloselyMonitoredRecipientControllerService,
  MonitoredParameterResponseDto,
} from '@core/generated';
import { RecipientsSection } from '@features/notification/recipients-section/recipients-section';
import { closelyMonitoredRecipients } from '@features/notification/recipients-section/recipients-source';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { InlineMessage } from '@ui/inline-message/inline-message';
import { SidePanelLayout } from '@ui/side-panel-layout/side-panel-layout';
import Table from '@ui/table/table';
import { GridOptions } from 'ag-grid-community';
import { firstValueFrom } from 'rxjs';
import { createColumns } from './columns';

@Component({
  selector: 'app-closely-monitored-page',
  imports: [Table, TranslatePipe, InlineMessage, RecipientsSection, SidePanelLayout],
  providers: [DatePipe],
  templateUrl: './closely-monitored-page.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export default class CloselyMonitoredPage {
  private readonly parameterApi = inject(CloselyMonitoredParameterControllerService);
  private readonly translateService = inject(TranslateService);
  private readonly view = inject(WorkbenchView);

  protected readonly columns = createColumns(inject(DatePipe));

  protected readonly recipientsSource = closelyMonitoredRecipients(
    inject(CloselyMonitoredRecipientControllerService),
  );

  protected readonly gridOptions: GridOptions<MonitoredParameterResponseDto> = {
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

  protected getRowId = (row: MonitoredParameterResponseDto): string => row.parameter.id;
}
