import { TestBed } from '@angular/core/testing';
import { provideNativeDateAdapter } from '@angular/material/core';
import { ActivatedRoute, convertToParamMap, Params } from '@angular/router';
import { MeasurementControllerService, MeasurementResponseDto } from '@core/generated';
import { ToastService } from '@core/notifications/toast.service';
import { provideTranslateService } from '@ngx-translate/core';
import { WorkbenchRouter, WorkbenchView } from '@scion/workbench';
import { FileDownloadService } from '@ui/file-download/file-download.service';
import { AllCommunityModule, GridApi, ModuleRegistry } from 'ag-grid-community';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import MeasurementsTable from './measurements-table';

// registered in main.ts, test bed never runs it
ModuleRegistry.registerModules([AllCommunityModule]);

const DAS_KEY_FILTER = { dasKey: { filterType: 'text', type: 'equals', filter: 'DAS-1' } };

interface DownloadAccess {
  gridApi: { set: (api: GridApi) => void };
  csvDownload: { download: () => Promise<void> };
}

describe('MeasurementsTable', () => {
  let measurementApi: {
    getMeasurements: ReturnType<typeof vi.fn>;
    getChartData: ReturnType<typeof vi.fn>;
    getMeasurementsCsv: ReturnType<typeof vi.fn>;
  };
  let fileDownload: { download: ReturnType<typeof vi.fn> };
  let toast: { error: ReturnType<typeof vi.fn> };

  beforeEach(() => {
    measurementApi = {
      getMeasurements: vi.fn(() => of({ rows: [], totalCount: 0 })),
      getChartData: vi.fn(() => of([])),
      getMeasurementsCsv: vi.fn(() => of(new Blob(['experimentName']))),
    };
    fileDownload = { download: vi.fn() };
    toast = { error: vi.fn() };
  });

  function configure(params: Params = {}): void {
    TestBed.configureTestingModule({
      imports: [MeasurementsTable],
      providers: [
        { provide: MeasurementControllerService, useValue: measurementApi },
        { provide: FileDownloadService, useValue: fileDownload },
        { provide: ToastService, useValue: toast },
        { provide: ActivatedRoute, useValue: { paramMap: of(convertToParamMap(params)) } },
        { provide: WorkbenchView, useValue: { id: 'view.3', title: undefined } },
        { provide: WorkbenchRouter, useValue: { navigate: vi.fn() } },
        provideTranslateService(),
        provideNativeDateAdapter(),
      ],
    });
  }

  async function requestedFilterModels(params?: Params): Promise<unknown[]> {
    configure(params);
    const fixture = TestBed.createComponent(MeasurementsTable);
    await fixture.whenStable();
    await vi.waitFor(() => expect(measurementApi.getMeasurements).toHaveBeenCalled());
    await fixture.whenStable();
    // getMeasurements(startRow, endRow, sortModel, filterModel)
    return measurementApi.getMeasurements.mock.calls.map(([, , , filterModel]) =>
      filterModel ? JSON.parse(filterModel as string) : undefined,
    );
  }

  it('loads the measurements once and unfiltered without a filter param', async () => {
    expect(await requestedFilterModels()).toEqual([undefined]);
  });

  it('loads the measurements once and filtered to the filter param', async () => {
    const filterModels = await requestedFilterModels({ filter: JSON.stringify(DAS_KEY_FILTER) });

    expect(filterModels).toEqual([DAS_KEY_FILTER]);
  });

  it('derives distinct, defined sensor ids from the selected rows only', () => {
    configure();
    const component = TestBed.createComponent(MeasurementsTable).componentInstance as unknown as {
      selectedRows: { set: (rows: MeasurementResponseDto[]) => void };
      selectedSensorIds: () => string[];
    };

    component.selectedRows.set([
      { sensorParameterId: '1' },
      { sensorParameterId: '2' },
      { sensorParameterId: '2' },
      { sensorParameterId: undefined },
    ]);

    expect(component.selectedSensorIds()).toEqual(['1', '2']);
  });

  it('updates the row color when a reload changes the state', async () => {
    const reading = { sensorParameterId: '1', timeoutStatus: true };
    measurementApi.getMeasurements.mockImplementation(() =>
      of({ rows: [{ ...reading }], totalCount: 1 }),
    );
    configure();
    const fixture = TestBed.createComponent(MeasurementsTable);
    await fixture.whenStable();
    const classes = () => fixture.nativeElement.querySelector('.ag-row[row-id="1"]')?.classList;
    await vi.waitFor(() => expect(classes()).toContain('measurement-row-timeout'));

    reading.timeoutStatus = false;
    fixture.nativeElement.querySelector('.reload-button').click();

    await vi.waitFor(() => expect(classes()).not.toContain('measurement-row-timeout'));
  });

  function downloadable(): DownloadAccess {
    configure();
    const component = TestBed.createComponent(MeasurementsTable)
      .componentInstance as unknown as DownloadAccess;
    component.gridApi.set({
      getSortModel: () => [],
      getFilterModel: () => ({}),
      getColumnState: () => [],
    } as unknown as GridApi);
    return component;
  }

  it('downloads the filtered measurements as CSV', async () => {
    await downloadable().csvDownload.download();

    expect(measurementApi.getMeasurementsCsv).toHaveBeenCalled();
    expect(fileDownload.download.mock.calls[0][1]).toBe('measurements.csv');
    expect(toast.error).not.toHaveBeenCalled();
  });

  it.each([
    ['startDate', 0],
    ['startTime', 1],
    ['endDate', 2],
    ['endTime', 3],
  ])('shows the translated %s message for empty and unparseable input', async (key, index) => {
    configure();
    const fixture = TestBed.createComponent(MeasurementsTable);
    await fixture.whenStable();
    const field = fixture.nativeElement.querySelectorAll('.range-controls mat-form-field')[index];
    const input: HTMLInputElement = field.querySelector('input');

    for (const text of ['', 'x']) {
      input.value = text;
      input.dispatchEvent(new Event('input'));
      input.dispatchEvent(new Event('blur'));
      await fixture.whenStable();

      expect(field.querySelector('mat-error')?.textContent).toBe(
        `measurements-table.form.${key}.validation.required`,
      );
    }
  });
});
