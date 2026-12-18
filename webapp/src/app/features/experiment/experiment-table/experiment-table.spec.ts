import { computed, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { PermissionsService } from '@core/auth/permissions.service';
import { ToastService } from '@core/notifications/toast.service';
import { OrganisationService } from '@features/admin/organisatoin/services/organisation.service';
import { ExperimentDialog } from '@features/experiment/experiment-dialog/experiment-dialog';
import { ExperimentService } from '@features/experiment/services/experiment.service';
import { provideTranslateService } from '@ngx-translate/core';
import { WorkbenchRouter, WorkbenchView } from '@scion/workbench';
import { FormDialogService } from '@ui/dialog/form-dialog.service';
import { FileDownloadService } from '@ui/file-download/file-download.service';
import { AllCommunityModule, ModuleRegistry } from 'ag-grid-community';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import ExperimentTable from './experiment-table';

// main.ts registers these for the app, the test bed never runs it
ModuleRegistry.registerModules([AllCommunityModule]);

const WRITABLE = 'experiment-writable';
const READ_ONLY = 'experiment-read-only';

interface Caller {
  canWriteAllExperiments: boolean;
  writeExperimentIds: string[];
}

const ADMIN: Caller = { canWriteAllExperiments: true, writeExperimentIds: [WRITABLE, READ_ONLY] };
const EXPERIMENT_PI: Caller = { canWriteAllExperiments: false, writeExperimentIds: [WRITABLE] };
const EXPERIMENT_USER: Caller = { canWriteAllExperiments: false, writeExperimentIds: [] };

describe('ExperimentTable', () => {
  let formDialog: { open: ReturnType<typeof vi.fn> };
  let experimentService: {
    getExperiments: ReturnType<typeof vi.fn>;
    getExperimentsCsv: ReturnType<typeof vi.fn>;
    experimentsSaved: ReturnType<typeof signal<number>>;
  };
  let fileDownload: { download: ReturnType<typeof vi.fn> };
  let toast: { error: ReturnType<typeof vi.fn> };
  let workbenchRouter: { navigate: ReturnType<typeof vi.fn> };

  beforeEach(() => {
    formDialog = { open: vi.fn() };
    experimentService = {
      getExperiments: vi.fn().mockResolvedValue({ rows: [], totalCount: 0 }),
      getExperimentsCsv: vi.fn().mockResolvedValue(new Blob(['name'])),
      experimentsSaved: signal(0),
    };
    fileDownload = { download: vi.fn() };
    toast = { error: vi.fn() };
    workbenchRouter = { navigate: vi.fn(() => Promise.resolve(true)) };
  });

  async function render(caller: Caller) {
    const ids = signal(caller.writeExperimentIds);
    TestBed.configureTestingModule({
      imports: [ExperimentTable],
      providers: [
        provideTranslateService(),
        WorkbenchView,
        { provide: FormDialogService, useValue: formDialog },
        { provide: ExperimentService, useValue: experimentService },
        { provide: OrganisationService, useValue: { allOrganisations: signal([]) } },
        { provide: FileDownloadService, useValue: fileDownload },
        { provide: ToastService, useValue: toast },
        { provide: WorkbenchRouter, useValue: workbenchRouter },
        {
          provide: PermissionsService,
          useValue: {
            canWriteAllExperiments: signal(caller.canWriteAllExperiments),
            hasAnyExperimentWriteAccess: computed(() => ids().length > 0),
            canWriteExperiment: (id: string) => ids().includes(id),
          },
        },
      ],
    });
    const fixture = TestBed.createComponent(ExperimentTable);
    await fixture.whenStable();
    return new TableView(fixture);
  }

  it('lets a read-only user view the selected experiment', async () => {
    const view = await render(EXPERIMENT_USER);
    expect(view.button('experiment.tableHeader.view')?.disabled).toBe(true);
    expect(view.button('experiment.tableHeader.edit')).toBeUndefined();

    await view.select(READ_ONLY);
    view.button('experiment.tableHeader.view')!.click();

    expect(formDialog.open).toHaveBeenCalledWith(ExperimentDialog, {
      experimentId: READ_ONLY,
      viewOnly: true,
    });
  });

  it('lets a writer view or edit an experiment they may write', async () => {
    const view = await render(EXPERIMENT_PI);
    await view.select(WRITABLE);

    view.button('experiment.tableHeader.view')!.click();
    view.button('experiment.tableHeader.edit')!.click();

    expect(formDialog.open.mock.calls).toEqual([
      [ExperimentDialog, { experimentId: WRITABLE, viewOnly: true }],
      [ExperimentDialog, { experimentId: WRITABLE, viewOnly: false }],
    ]);
  });

  it('lets a writer only view an experiment they may only read', async () => {
    const view = await render(EXPERIMENT_PI);

    await view.select(READ_ONLY);

    expect(view.button('experiment.tableHeader.view')?.disabled).toBe(false);
    expect(view.button('experiment.tableHeader.edit')?.disabled).toBe(true);
  });

  it('lets only an admin create an experiment', async () => {
    expect((await render(EXPERIMENT_PI)).button('experiment.tableHeader.create')).toBeUndefined();
    TestBed.resetTestingModule();

    const view = await render(ADMIN);
    view.button('experiment.tableHeader.create')!.click();

    expect(formDialog.open).toHaveBeenCalledWith(ExperimentDialog);
  });

  it('puts View, the one primary action, last and blue', async () => {
    const view = await render(ADMIN);

    expect(view.labels()).toEqual([
      'experiment.tableHeader.download',
      'experiment.tableHeader.edit',
      'experiment.tableHeader.create',
      'experiment.tableHeader.view',
    ]);
    expect(view.button('experiment.tableHeader.view')?.getAttribute('matbutton')).toBe('filled');
    expect(view.button('experiment.tableHeader.create')?.getAttribute('matbutton')).toBe('tonal');
    expect(view.button('experiment.tableHeader.edit')?.getAttribute('matbutton')).toBe('tonal');
  });

  it('reloads its rows whenever an experiment is saved', async () => {
    const view = await render(EXPERIMENT_USER);
    await view.gridReady(experimentService);
    const loadsBefore = experimentService.getExperiments.mock.calls.length;

    experimentService.experimentsSaved.set(1);
    await view.settle();

    await vi.waitFor(() =>
      expect(experimentService.getExperiments.mock.calls.length).toBeGreaterThan(loadsBefore),
    );
  });

  it('debounces search input and refreshes rows and CSV export with the search term', async () => {
    vi.useFakeTimers();
    try {
      const view = await render(EXPERIMENT_USER);
      await view.gridReady(experimentService);
      const loadsBefore = experimentService.getExperiments.mock.calls.length;

      view.fixture.componentInstance.onSearch('alpine');
      await vi.advanceTimersByTimeAsync(250);
      await view.settle();

      expect(view.fixture.componentInstance.searchTerm()).toBe('alpine');
      expect(experimentService.getExperiments.mock.calls.length).toBeGreaterThan(loadsBefore);
      expect(experimentService.getExperiments.mock.lastCall?.[1]).toBe('alpine');

      view.button('experiment.tableHeader.download')!.click();
      await vi.waitFor(() => expect(experimentService.getExperimentsCsv).toHaveBeenCalled());
      expect(experimentService.getExperimentsCsv.mock.lastCall?.[2]).toBe('alpine');
    } finally {
      vi.useRealTimers();
    }
  });

  it('downloads the experiments as CSV', async () => {
    const view = await render(EXPERIMENT_USER);
    await view.gridReady(experimentService);

    view.button('experiment.tableHeader.download')!.click();

    await vi.waitFor(() => expect(fileDownload.download).toHaveBeenCalled());
    expect(fileDownload.download.mock.calls[0][1]).toBe('experiments.csv');
  });

  it('shows the measurements of an experiment in a new tab, even without sensors', async () => {
    experimentService.getExperiments.mockResolvedValue({
      rows: [{ id: READ_ONLY, name: 'Gas Path', sensorCount: 0 }],
      totalCount: 1,
    });
    const view = await render(EXPERIMENT_USER);

    await view.showMeasurements(0);

    expect(workbenchRouter.navigate).toHaveBeenCalledWith(
      [
        '/measurements-table',
        {
          filter: JSON.stringify({ experimentName: { filterType: 'set', values: ['Gas Path'] } }),
        },
      ],
      { target: 'blank' },
    );
  });

  it('shows the literature of an experiment in a new tab', async () => {
    experimentService.getExperiments.mockResolvedValue({
      rows: [{ id: READ_ONLY, name: 'Gas Path', abbreviation: 'HG-A' }],
      totalCount: 1,
    });
    const view = await render(EXPERIMENT_USER);

    const item = await view.menuItem(0, 'experiment.table.showLiterature');
    expect(item.disabled).toBe(false);
    item.click();

    expect(workbenchRouter.navigate).toHaveBeenCalledWith(
      [
        '/fulcrum-document-table',
        {
          filter: JSON.stringify({
            keywords: { filterType: 'set', values: ['Experiment HG-A'] },
          }),
        },
      ],
      { target: 'blank' },
    );
  });

  it('explains why an experiment without abbreviation has no literature', async () => {
    experimentService.getExperiments.mockResolvedValue({
      rows: [{ id: READ_ONLY, name: 'Gas Path' }],
      totalCount: 1,
    });
    const view = await render(EXPERIMENT_USER);

    const item = await view.menuItem(0, 'experiment.table.showLiterature');

    expect(item.disabled).toBe(true);
    item.parentElement!.dispatchEvent(new MouseEvent('mouseenter'));
    await vi.waitFor(() =>
      expect(document.querySelector('.mat-mdc-tooltip')?.textContent?.trim()).toBe(
        'experiment.table.noAbbreviation',
      ),
    );
  });

  it('toasts a failed CSV download', async () => {
    experimentService.getExperimentsCsv.mockRejectedValue(new Error('500'));
    const view = await render(EXPERIMENT_USER);
    await view.gridReady(experimentService);

    view.button('experiment.tableHeader.download')!.click();

    await vi.waitFor(() =>
      expect(toast.error).toHaveBeenCalledWith('experiment.error.downloadFailed'),
    );
  });
});

class TableView {
  private readonly element: HTMLElement;

  constructor(public readonly fixture: ComponentFixture<ExperimentTable>) {
    this.element = fixture.nativeElement as HTMLElement;
  }

  labels(): string[] {
    return [...this.element.querySelectorAll('app-table-header button')].map(
      (button) => button.textContent?.trim() ?? '',
    );
  }

  button(label: string): HTMLButtonElement | undefined {
    return [...this.element.querySelectorAll<HTMLButtonElement>('app-table-header button')].find(
      (button) => button.textContent?.includes(label),
    );
  }

  /**
   * Waits until the grid asked for its first rows: it is ready then, and the CSV download needs
   * its filter and sort model.
   */
  async gridReady(experimentService: { getExperiments: ReturnType<typeof vi.fn> }): Promise<void> {
    await vi.waitFor(() => expect(experimentService.getExperiments).toHaveBeenCalled());
  }

  async settle(): Promise<void> {
    await this.fixture.whenStable();
  }

  async showMeasurements(rowIndex: number): Promise<void> {
    const item = await this.menuItem(rowIndex, 'experiment.table.showMeasurements');
    expect(item.disabled).toBe(false);
    item.click();
  }

  async menuItem(rowIndex: number, labelKey: string): Promise<HTMLButtonElement> {
    // ag-grid column virtualisation skips the last column in the narrow test bed
    this.element.style.display = 'block';
    this.element.style.width = '4000px';
    const trigger = await vi.waitFor(() => {
      const trigger = this.element.querySelector<HTMLElement>(
        `.ag-row[row-index="${rowIndex}"] .ag-cell[col-id="actions"] button[aria-label="common.rowActions"]`,
      );
      if (!trigger) throw new Error('row actions not shown');
      return trigger;
    });
    trigger.click();
    return vi.waitFor(() => {
      const item = [...document.querySelectorAll<HTMLButtonElement>('[mat-menu-item]')].find(
        (button) => button.textContent?.includes(labelKey),
      );
      if (!item) throw new Error(`${labelKey} menu item not shown`);
      return item;
    });
  }

  async select(experimentId: string): Promise<void> {
    this.fixture.componentInstance.onSelectionChanged([{ id: experimentId }]);
    await this.fixture.whenStable();
  }
}
