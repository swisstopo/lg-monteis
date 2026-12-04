import { computed, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { PermissionsService } from '@core/auth/permissions.service';
import {
  ExperimentControllerService,
  SensorControllerService,
  SensorParameterRowResponseDto,
} from '@core/generated';
import { ToastService } from '@core/notifications/toast.service';
import { provideTranslateService, TranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { FormDialogService } from '@ui/dialog/form-dialog.service';
import { FileDownloadService } from '@ui/file-download/file-download.service';
import { AllCommunityModule, ModuleRegistry } from 'ag-grid-community';
import { of, Subject, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import SensorTable from './sensor-table';

// main.ts registers these for the app, the test bed never runs it
ModuleRegistry.registerModules([AllCommunityModule]);

const REFRESH_SELECTED = 'Refresh selected from Fulcrum';
const REFRESH_ALL = 'Refresh all from Fulcrum';

const TRANSLATIONS = {
  sensor: {
    tableHeader: {
      edit: 'Edit Sensor',
      view: 'View',
      refreshSelected: REFRESH_SELECTED,
      refreshAll: REFRESH_ALL,
    },
    fulcrumRefresh: {
      success: 'Refreshed.',
      andMore: '{{sensors}} and {{count}} more',
      withoutFulcrumId: 'No Fulcrum ID: {{sensors}}.',
    },
  },
};

interface Caller {
  canWriteAllExperiments: boolean;
  writeExperimentIds: string[];
}

const EXPERIMENT_PI: Caller = {
  canWriteAllExperiments: false,
  writeExperimentIds: ['experiment-1'],
};
const EXPERIMENT_USER: Caller = { canWriteAllExperiments: false, writeExperimentIds: [] };

function row(sensorId: string, parameterId?: string): SensorParameterRowResponseDto {
  return {
    sensorId,
    name: `Sensor ${sensorId}`,
    fulcrumId: `fulcrum-${sensorId}`,
    parameter: parameterId ? { id: parameterId } : undefined,
  };
}

function rowWithoutFulcrumId(sensorId: string): SensorParameterRowResponseDto {
  return { ...row(sensorId), fulcrumId: undefined };
}

describe('SensorTable', () => {
  let api: Record<string, ReturnType<typeof vi.fn>>;
  let toast: Record<'success' | 'warning' | 'error', ReturnType<typeof vi.fn>>;

  beforeEach(() => {
    api = {
      getSensors: vi.fn(() => of({ rows: [], totalCount: 0 })),
      findAllFormulas: vi.fn(() => of([])),
      findAllTypes: vi.fn(() => of([])),
      refreshFromFulcrum: vi.fn(() => of(null)),
    };
    toast = { success: vi.fn(), warning: vi.fn(), error: vi.fn() };
  });

  async function render(caller: Caller = EXPERIMENT_PI) {
    const ids = signal(caller.writeExperimentIds);
    TestBed.configureTestingModule({
      imports: [SensorTable],
      providers: [
        provideTranslateService(),
        WorkbenchView,
        { provide: SensorControllerService, useValue: api },
        { provide: ExperimentControllerService, useValue: {} },
        { provide: FormDialogService, useValue: { open: vi.fn() } },
        { provide: FileDownloadService, useValue: { download: vi.fn() } },
        { provide: ToastService, useValue: toast },
        {
          provide: PermissionsService,
          useValue: {
            canWriteAllExperiments: signal(caller.canWriteAllExperiments),
            hasAnyExperimentWriteAccess: computed(
              () => caller.canWriteAllExperiments || ids().length > 0,
            ),
          },
        },
      ],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', TRANSLATIONS);
    translate.use('en');
    const fixture = TestBed.createComponent(SensorTable);
    await fixture.whenStable();
    return new TableView(fixture, api);
  }

  function refreshFails() {
    api['refreshFromFulcrum'].mockReturnValue(throwError(() => new Error('502')));
  }

  it('offers no refresh to a user who can write no experiment', async () => {
    const view = await render(EXPERIMENT_USER);

    expect(view.button(REFRESH_ALL)).toBeUndefined();
    expect(view.button(REFRESH_SELECTED)).toBeUndefined();
  });

  it('refreshes every visible sensor when nothing is selected', async () => {
    const view = await render();

    view.button(REFRESH_ALL)!.click();

    await vi.waitFor(() => expect(api['refreshFromFulcrum']).toHaveBeenCalledWith({}));
  });

  it('refreshes the selected sensors once each, however many of their rows are selected', async () => {
    const view = await render();

    await view.select(row('sensor-1', 'p1'), row('sensor-1', 'p2'), row('sensor-2'));
    view.button(REFRESH_SELECTED)!.click();

    await vi.waitFor(() =>
      expect(api['refreshFromFulcrum']).toHaveBeenCalledWith({
        sensorIds: ['sensor-1', 'sensor-2'],
      }),
    );
    expect(view.button(REFRESH_ALL)).toBeUndefined();
  });

  it('warns at once about selected sensors without fulcrum id and sends only the others', async () => {
    const view = await render();

    await view.select(row('sensor-1'), rowWithoutFulcrumId('sensor-2'));
    view.button(REFRESH_SELECTED)!.click();

    expect(toast.warning).toHaveBeenCalledWith('No Fulcrum ID: Sensor sensor-2.');
    await vi.waitFor(() =>
      expect(api['refreshFromFulcrum']).toHaveBeenCalledWith({ sensorIds: ['sensor-1'] }),
    );
  });

  it('sends nothing when no selected sensor has a fulcrum id', async () => {
    const view = await render();

    await view.select(rowWithoutFulcrumId('sensor-1'), rowWithoutFulcrumId('sensor-2'));
    view.button(REFRESH_SELECTED)!.click();

    expect(toast.warning).toHaveBeenCalledWith('No Fulcrum ID: Sensor sensor-1, Sensor sensor-2.');
    await view.settle();
    expect(api['refreshFromFulcrum']).not.toHaveBeenCalled();
  });

  it('names at most 10 sensors without fulcrum id and counts the rest', async () => {
    const view = await render();

    await view.select(...Array.from({ length: 12 }, (_, i) => rowWithoutFulcrumId(`s${i + 1}`)));
    view.button(REFRESH_SELECTED)!.click();

    expect(toast.warning).toHaveBeenCalledWith(
      `No Fulcrum ID: ${Array.from({ length: 10 }, (_, i) => `Sensor s${i + 1}`).join(', ')} and 2 more.`,
    );
  });

  it('toasts the success of a refresh', async () => {
    const view = await render();

    view.button(REFRESH_ALL)!.click();

    await vi.waitFor(() => expect(toast.success).toHaveBeenCalledWith('Refreshed.'));
    expect(toast.warning).not.toHaveBeenCalled();
  });

  it('disables the refresh while it runs', async () => {
    const answer = new Subject<null>();
    api['refreshFromFulcrum'].mockReturnValue(answer);
    const view = await render();

    view.button(REFRESH_ALL)!.click();
    await view.settle();
    expect(view.button(REFRESH_ALL)?.disabled).toBe(true);

    answer.next(null);
    answer.complete();
    await vi.waitFor(() => expect(view.button(REFRESH_ALL)?.disabled).toBe(false));
  });

  it('leaves a failed refresh to the global error toast, re-enables it and reloads the rows', async () => {
    refreshFails();
    const view = await render();
    await view.gridReady();
    const loadsBefore = api['getSensors'].mock.calls.length;

    view.button(REFRESH_ALL)!.click();

    await vi.waitFor(() =>
      expect(api['getSensors'].mock.calls.length).toBeGreaterThan(loadsBefore),
    );
    await view.settle();
    expect(view.button(REFRESH_ALL)?.disabled).toBe(false);
    expect(toast.success).not.toHaveBeenCalled();
    expect(toast.warning).not.toHaveBeenCalled();
    expect(toast.error).not.toHaveBeenCalled();
  });

  it('reloads the rows after a refresh', async () => {
    const view = await render();
    await view.gridReady();
    const loadsBefore = api['getSensors'].mock.calls.length;

    view.button(REFRESH_ALL)!.click();

    await vi.waitFor(() =>
      expect(api['getSensors'].mock.calls.length).toBeGreaterThan(loadsBefore),
    );
  });

  it('edits only a single selected sensor', async () => {
    const view = await render({ canWriteAllExperiments: true, writeExperimentIds: [] });

    await view.select(row('sensor-1', 'p1'), row('sensor-1', 'p2'));
    expect(view.button('Edit Sensor')?.disabled).toBe(false);

    await view.select(row('sensor-1'), row('sensor-2'));
    expect(view.button('Edit Sensor')?.disabled).toBe(true);
  });
});

class TableView {
  readonly element: HTMLElement;

  constructor(
    readonly fixture: ComponentFixture<SensorTable>,
    private readonly api: Record<string, ReturnType<typeof vi.fn>>,
  ) {
    this.element = fixture.nativeElement as HTMLElement;
  }

  button(label: string): HTMLButtonElement | undefined {
    return [...this.element.querySelectorAll<HTMLButtonElement>('app-table-header button')].find(
      (button) => button.textContent?.includes(label),
    );
  }

  async gridReady(): Promise<void> {
    await vi.waitFor(() => expect(this.api['getSensors']).toHaveBeenCalled());
  }

  async settle(): Promise<void> {
    await this.fixture.whenStable();
  }

  async select(...rows: SensorParameterRowResponseDto[]): Promise<void> {
    this.fixture.componentInstance.onSelectionChanged(rows);
    await this.fixture.whenStable();
  }
}
