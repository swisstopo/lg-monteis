import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import { MatProgressSpinner } from '@angular/material/progress-spinner';
import { PermissionsService } from '@core/auth/permissions.service';
import { ExperimentResponseDto } from '@core/generated';
import { OrganisationService } from '@features/admin/organisatoin/services/organisation.service';
import { ExperimentDialog } from '@features/experiment/experiment-dialog/experiment-dialog';
import { ExperimentService } from '@features/experiment/services/experiment.service';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { FormDialogService } from '@ui/dialog/form-dialog.service';
import { InlineMessage } from '@ui/inline-message/inline-message';
import { TableHeader } from '@ui/table-header/table-header';
import { TablePage } from '@ui/table-page/table-page';
import { createCsvDownload } from '@ui/table/csv-download';
import { createPagedDatasource } from '@ui/table/paged-datasource.factory';
import Table from '@ui/table/table';
import { GridApi, GridOptions } from 'ag-grid-community';
import { Subject, debounceTime, distinctUntilChanged } from 'rxjs';
import { createColumns } from './columns';

@Component({
  selector: 'app-experiment-table',
  imports: [
    TableHeader,
    MatButton,
    MatIcon,
    MatProgressSpinner,
    TranslatePipe,
    Table,
    TablePage,
    InlineMessage,
  ],
  providers: [DatePipe],
  templateUrl: './experiment-table.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export default class ExperimentTable {
  private readonly datePipe = inject(DatePipe);
  private readonly formDialog = inject(FormDialogService);
  private readonly experimentService = inject(ExperimentService);
  private readonly organisationService = inject(OrganisationService);
  private readonly translateService = inject(TranslateService);
  private readonly view = inject(WorkbenchView);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly permissions = inject(PermissionsService);

  private readonly searchInput$ = new Subject<string>();
  readonly searchTerm = signal<string>('');
  private initializedSearch = false;

  private readonly organisationNames = computed(
    () => new Map(this.organisationService.allOrganisations().map((o) => [o.id, o.name])),
  );
  protected readonly wrappedCols = createColumns(
    this.datePipe,
    (id) => this.organisationNames().get(id) ?? id,
    () => this.searchTerm(),
  );
  protected readonly selectedExperimentId = signal<string | undefined>(undefined);
  protected readonly canEditSelected = computed(() => {
    const experimentId = this.selectedExperimentId();
    return experimentId !== undefined && this.permissions.canWriteExperiment(experimentId);
  });
  protected readonly totalCount = signal<number | undefined>(undefined);
  protected readonly loadError = signal(false);
  private readonly gridApi = signal<GridApi | undefined>(undefined);
  protected readonly csvDownload = createCsvDownload({
    gridApi: this.gridApi,
    fetchCsv: (sortModel, filterModel) =>
      this.experimentService.getExperimentsCsv(sortModel, filterModel, this.searchTerm()),
    fileName: 'experiments.csv',
    failedMessageKey: 'experiment.error.downloadFailed',
  });

  protected readonly gridOptions: GridOptions<ExperimentResponseDto> = {
    autoSizeStrategy: {
      type: 'fitCellContents',
      scaleUpToFitGridWidth: true,
      // Without this, the scale-up only runs once on first render, so toggling the sidenav
      // (which resizes the grid's container) leaves the columns sized for the old width.
      // This is needed because the experiment has too little columns once they get more we can transform this
      // to the same logic as the other tables in this application.
      continuous: true,
    },
  };

  protected readonly datasource = createPagedDatasource(
    (params) => this.experimentService.getExperiments(params, this.searchTerm()),
    this.totalCount,
    this.loadError,
  );

  constructor() {
    this.searchInput$
      .pipe(debounceTime(250), distinctUntilChanged(), takeUntilDestroyed(this.destroyRef))
      .subscribe((term) => this.searchTerm.set(term));

    // SCION Workbench: Dynamically update the tab title whenever the data changes
    effect(() => {
      this.view.title = this.translateService.translate('tab.experiment')();
    });

    // the cells only show organisation names once the organisations have loaded
    effect(() => {
      this.organisationNames();
      untracked(() => this.gridApi()?.refreshCells({ force: true }));
    });

    effect(() => {
      this.searchTerm();
      if (!this.initializedSearch) {
        this.initializedSearch = true;
        return;
      }
      untracked(() => this.gridApi()?.refreshInfiniteCache());
    });

    // the infinite row model has no way to notice a save in the dialog, so the visible pages are
    // fetched again on every one
    effect(() => {
      this.experimentService.experimentsSaved();
      untracked(() => this.gridApi()?.refreshInfiniteCache());
    });
  }

  onGridReady(api: GridApi): void {
    this.gridApi.set(api);
  }

  onSelectionChanged(rows: ExperimentResponseDto[]): void {
    this.selectedExperimentId.set(rows[0]?.id);
  }

  onCreate(): void {
    this.formDialog.open(ExperimentDialog);
  }

  onView(): void {
    this.openSelected(true);
  }

  onEdit(): void {
    this.openSelected(false);
  }

  private openSelected(viewOnly: boolean): void {
    const experimentId = this.selectedExperimentId();
    if (experimentId !== undefined) {
      this.formDialog.open(ExperimentDialog, { experimentId, viewOnly });
    }
  }

  onSearch(term: string): void {
    this.searchInput$.next(term);
  }

  protected getExperimentRowId = (row: ExperimentResponseDto): string => String(row.id);
}
