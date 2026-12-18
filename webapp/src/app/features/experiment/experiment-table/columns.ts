import { DatePipe } from '@angular/common';
import { inject } from '@angular/core';
import { DirectoryUserDto, ExperimentResponseDto } from '@core/generated';
import { userDisplayName } from '@core/user-directory/user-name';
import { OrganisationService } from '@features/admin/organisatoin/services/organisation.service';
import { OwnersCellRenderer } from '@features/experiment/owners/owners-cell-renderer';
import { ExperimentService } from '@features/experiment/services/experiment.service';
import {
  experimentKeywordFilterModel,
  fulcrumDocumentTableLink,
} from '@features/fulcrum-document/fulcrum-document-table-link';
import {
  experimentFilterModel,
  measurementsTableLink,
} from '@features/measurements/measurements-table-link';
import { TranslateService } from '@ngx-translate/core';
import { WorkbenchRouter } from '@scion/workbench';
import { MultiSelectFilter } from '@ui/filters/multi-select-filter/multi-select-filter';
import {
  HighlightTextCellParams,
  HighlightTextCellRenderer,
} from '@ui/highlight-text/highlight-text';
import { CopyCellRenderer } from '@ui/table/copy-cell-renderer/copy-cell-renderer';
import { rowActionsColumn } from '@ui/table/row-actions-cell-renderer/row-actions-cell-renderer';
import { TableColumn } from '@ui/table/table.types';
import { ICellRendererParams } from 'ag-grid-community';
import StatusEnum = ExperimentResponseDto.StatusEnum;

export function createColumns(
  datePipe: DatePipe,
  organisationName: (id: string) => string,
  getSearchQuery: () => string = () => '',
): TableColumn<ExperimentResponseDto>[] {
  const translateService = inject(TranslateService);
  const experimentService = inject(ExperimentService);
  const organisationService = inject(OrganisationService);
  const workbenchRouter = inject(WorkbenchRouter);

  const highlightParams = (
    getDisplayText?: (params: ICellRendererParams) => string,
  ): HighlightTextCellParams =>
    ({
      getSearchQuery,
      ...(getDisplayText ? { getDisplayText } : {}),
    }) as HighlightTextCellParams;

  const formatStatus = (value: unknown): string => {
    switch (value) {
      case StatusEnum.Active:
        return translateService.translate('experiment.status.option.active.label')();
      case StatusEnum.Historic:
        return translateService.translate('experiment.status.option.historic.label')();
      case StatusEnum.Upcoming:
        return translateService.translate('experiment.status.option.upcoming.label')();
      default:
        return value != null ? String(value) : '';
    }
  };

  return [
    {
      field: 'name',
      headerName: translateService.translate('experiment.name.label')(),
      sortable: true,
      filter: 'agTextColumnFilter',
      cellRenderer: HighlightTextCellRenderer,
      cellRendererParams: highlightParams(),
    },
    {
      field: 'abbreviation',
      headerName: translateService.translate('experiment.abbreviation.label')(),
      sortable: true,
      filter: 'agTextColumnFilter',
      cellRenderer: HighlightTextCellRenderer,
      cellRendererParams: highlightParams(),
    },
    {
      field: 'status',
      headerName: translateService.translate('experiment.status.label')(),
      sortable: true,
      filter: MultiSelectFilter,
      valueFormatter: (params) => formatStatus(params.value),
      cellRenderer: HighlightTextCellRenderer,
      cellRendererParams: highlightParams((params) => formatStatus(params.value)),
      filterParams: {
        valuesProvider: () =>
          Promise.resolve([
            {
              displayName: translateService.translate('experiment.status.option.active.label')(),
              value: 'ACTIVE',
            },
            {
              displayName: translateService.translate('experiment.status.option.historic.label')(),
              value: 'HISTORIC',
            },
            {
              displayName: translateService.translate('experiment.status.option.upcoming.label')(),
              value: 'UPCOMING',
            },
          ]),
      },
    },
    {
      field: 'period.start',
      headerName: translateService.translate('experiment.period.start.label')(),
      sortable: true,
      filter: 'agDateColumnFilter',
      valueFormatter: (params) => datePipe.transform(params.value, 'mediumDate') ?? '',
    },
    {
      field: 'period.end',
      headerName: translateService.translate('experiment.period.end.label')(),
      sortable: true,
      filter: 'agDateColumnFilter',
      valueFormatter: (params) => datePipe.transform(params.value, 'mediumDate') ?? '',
    },
    {
      field: 'sensorCount',
      headerName: translateService.translate('experiment.sensorCount.label')(),
      sortable: true,
      filter: 'agNumberColumnFilter',
      cellRenderer: HighlightTextCellRenderer,
      cellRendererParams: highlightParams(),
    },
    {
      // names live in Keycloak, the backend can filter by owner id but not sort by name
      field: 'owners',
      headerName: translateService.translate('experiment.owners.label')(),
      sortable: false,
      filter: MultiSelectFilter,
      filterParams: {
        valuesProvider: async () => {
          const owners = await experimentService.findAllVisibleOwners();
          return owners.map((owner) => ({
            displayName: userDisplayName(owner),
            value: owner.id,
          }));
        },
        blankOptionLabel: translateService.translate('experiment.owners.none')(),
      },
      valueFormatter: (params) =>
        (params.value as DirectoryUserDto[] | undefined)?.map(userDisplayName).join(', ') ?? '',
      cellRenderer: OwnersCellRenderer,
    },
    {
      field: 'organisationIds',
      headerName: translateService.translate('experiment.organisations.label')(),
      sortable: true,
      filter: MultiSelectFilter,
      filterParams: {
        valuesProvider: () =>
          Promise.resolve(
            organisationService
              .allOrganisations()
              .flatMap(({ id, name }) => (id ? [{ displayName: name ?? id, value: id }] : [])),
          ),
        blankOptionLabel: translateService.translate('experiment.organisations.none')(),
      },
      // sorted like the backend sorts the column, by the alphabetically first organisation
      valueFormatter: (params) => sortedNames(params.value, organisationName),
      tooltip: (params) => sortedNames(params.value, organisationName),
      cellRenderer: HighlightTextCellRenderer,
      cellRendererParams: highlightParams((params) =>
        sortedNames(params.value as string[] | undefined, organisationName),
      ),
    },
    {
      field: 'comment',
      headerName: translateService.translate('experiment.comment.label')(),
      sortable: true,
      filter: 'agTextColumnFilter',
      tooltip: (params) => params.value,
      width: 450,
      suppressAutoSize: true,
      cellRenderer: HighlightTextCellRenderer,
      cellRendererParams: highlightParams(),
    },
    {
      field: 'id',
      headerName: translateService.translate('experiment.id.label')(),
      sortable: false,
      filter: false,
      cellRenderer: CopyCellRenderer,
    },
    {
      ...rowActionsColumn<ExperimentResponseDto>([
        {
          labelKey: 'experiment.table.showMeasurements',
          icon: 'text-link--analysis',
          // blank, not auto: auto would re-filter every open measurement table tab
          run: ({ name }) => {
            if (!name) return;
            void workbenchRouter.navigate(measurementsTableLink(experimentFilterModel(name)), {
              target: 'blank',
            });
          },
        },
        {
          labelKey: 'experiment.table.showLiterature',
          icon: 'ibm-watson--knowledge-studio',
          disabled: ({ abbreviation }) => !abbreviation,
          tooltipKey: 'experiment.table.noAbbreviation',
          // blank, not auto: auto would re-filter every open fulcrum document table tab
          run: ({ abbreviation }) => {
            if (!abbreviation) return;
            void workbenchRouter.navigate(
              fulcrumDocumentTableLink(experimentKeywordFilterModel(abbreviation)),
              { target: 'blank' },
            );
          },
        },
      ]),
      headerName: translateService.translate('experiment.table.details')(),
      width: 96,
    },
  ];
}

function sortedNames(ids: string[] | undefined, name: (id: string) => string): string {
  return (ids ?? [])
    .map(name)
    .sort((a, b) => a.localeCompare(b))
    .join(', ');
}
