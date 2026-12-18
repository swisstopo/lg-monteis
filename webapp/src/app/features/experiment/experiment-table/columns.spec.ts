import { DatePipe } from '@angular/common';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { OrganisationService } from '@features/admin/organisatoin/services/organisation.service';
import { OwnersCellRenderer } from '@features/experiment/owners/owners-cell-renderer';
import { ExperimentService } from '@features/experiment/services/experiment.service';
import { ALICE, BOB } from '@features/experiment/testing/experiment-fixtures';
import { provideTranslateService } from '@ngx-translate/core';
import { WorkbenchRouter } from '@scion/workbench';
import { HighlightTextCellRenderer } from '@ui/highlight-text/highlight-text';
import { ICellRendererParams, ValueFormatterParams } from 'ag-grid-community';
import { beforeEach, describe, expect, it, Mocked, vi } from 'vitest';
import { createColumns } from './columns';

const ORGANISATION_NAMES: Record<string, string> = { beta: 'Beta', gamma: 'Gamma' };

describe('experiment columns', () => {
  let experimentService: Mocked<Pick<ExperimentService, 'findAllVisibleOwners'>>;

  beforeEach(() => {
    experimentService = { findAllVisibleOwners: vi.fn().mockResolvedValue([ALICE, BOB]) };
    TestBed.configureTestingModule({
      providers: [
        provideTranslateService(),
        { provide: ExperimentService, useValue: experimentService },
        { provide: WorkbenchRouter, useValue: { navigate: vi.fn() } },
        {
          provide: OrganisationService,
          useValue: {
            allOrganisations: signal([
              { id: 'eth', name: 'ETH Zürich' },
              { id: 'swisstopo', name: 'swisstopo' },
            ]),
          },
        },
      ],
    });
  });

  function columns(getSearchQuery: () => string = () => '') {
    return TestBed.runInInjectionContext(() =>
      createColumns(new DatePipe('en-US'), (id) => ORGANISATION_NAMES[id] ?? id, getSearchQuery),
    );
  }

  function column(field: string) {
    return columns().find((column) => column.field === field)!;
  }

  function ownerColumn() {
    return column('owners');
  }

  function organisationColumn() {
    return column('organisationIds');
  }

  it('shows the abbreviation right after the name, sortable and text-filterable', () => {
    const columns = TestBed.runInInjectionContext(() =>
      createColumns(new DatePipe('en-US'), (id) => id),
    );
    const fields = columns.map((column) => column.field);

    expect(fields.indexOf('abbreviation')).toBe(fields.indexOf('name') + 1);
    expect(column('abbreviation')).toMatchObject({
      headerName: 'experiment.abbreviation.label',
      sortable: true,
      filter: 'agTextColumnFilter',
    });
  });

  it('cannot sort by owner, the names live in Keycloak', () => {
    const column = ownerColumn();

    expect(column.sortable).toBe(false);
    expect(column.cellRenderer).toBe(OwnersCellRenderer);
  });

  it('filters by the visible owners, by name but on their id', async () => {
    const values = await ownerColumn().filterParams.valuesProvider();

    expect(values).toEqual([
      { displayName: 'Alice Muster', value: 'alice' },
      { displayName: 'Bob Beispiel', value: 'bob' },
    ]);
  });

  it('offers no owner as a filter value', () => {
    expect(ownerColumn().filterParams.blankOptionLabel).toBe('experiment.owners.none');
  });

  it('exports the owner names separated by commas', () => {
    const format = ownerColumn().valueFormatter as (params: ValueFormatterParams) => string;

    expect(format({ value: [ALICE, BOB] } as ValueFormatterParams)).toBe(
      'Alice Muster, Bob Beispiel',
    );
    expect(format({ value: undefined } as ValueFormatterParams)).toBe('');
  });

  it('sorts by organisation', () => {
    expect(organisationColumn().sortable).toBe(true);
  });

  it('filters by the organisations, by name but on their id', async () => {
    const values = await organisationColumn().filterParams.valuesProvider();

    expect(values).toEqual([
      { displayName: 'ETH Zürich', value: 'eth' },
      { displayName: 'swisstopo', value: 'swisstopo' },
    ]);
  });

  it('shows the organisation names sorted, like the column sorts', () => {
    const format = organisationColumn().valueFormatter as (params: ValueFormatterParams) => string;

    expect(format({ value: ['gamma', 'beta'] } as ValueFormatterParams)).toBe('Beta, Gamma');
  });

  it('offers no organisation as a filter value', () => {
    expect(organisationColumn().filterParams.blankOptionLabel).toBe(
      'experiment.organisations.none',
    );
  });

  it('uses HighlightTextCellRenderer on highlighted columns', () => {
    const highlightedFields = columns()
      .filter((col) => col.cellRenderer === HighlightTextCellRenderer)
      .map((col) => col.field);

    expect(highlightedFields).toEqual([
      'name',
      'abbreviation',
      'status',
      'sensorCount',
      'organisationIds',
      'comment',
    ]);
  });

  it('passes search query and formatted display text to highlighted columns', () => {
    const cols = columns(() => 'active');

    const nameCol = cols.find((col) => col.field === 'name')!;
    expect(nameCol.cellRendererParams.getSearchQuery()).toBe('active');

    const statusCol = cols.find((col) => col.field === 'status')!;
    expect(statusCol.cellRendererParams.getSearchQuery()).toBe('active');
    expect(
      statusCol.cellRendererParams.getDisplayText({ value: 'ACTIVE' } as ICellRendererParams),
    ).toBe('experiment.status.option.active.label');
  });

  it('ends with the row actions, under a Details header', () => {
    const column = columns().at(-1)!;

    expect(column.colId).toBe('actions');
    expect(column.headerName).toBe('experiment.table.details');
    expect(column.sortable).toBe(false);
    expect(column.filter).toBe(false);
  });
});
