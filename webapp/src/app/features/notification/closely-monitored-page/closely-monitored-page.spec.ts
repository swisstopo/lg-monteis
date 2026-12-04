import { TestbedHarnessEnvironment } from '@angular/cdk/testing/testbed';
import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatButtonHarness } from '@angular/material/button/testing';
import { MatChipHarness } from '@angular/material/chips/testing';
import { MatSelectHarness } from '@angular/material/select/testing';
import {
  CloselyMonitoredParameterControllerService,
  CloselyMonitoredParameterResponseDto,
  DirectoryUserDto,
  RecipientCandidateDto,
  RecipientControllerService,
} from '@core/generated';
import { provideTranslateService, TranslateService } from '@ngx-translate/core';
import translationsEN from '@public/i18n/en.json';
import { WorkbenchRouter, WorkbenchView } from '@scion/workbench';
import { AllCommunityModule, ModuleRegistry } from 'ag-grid-community';
import { Observable, of, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import CloselyMonitoredPage from './closely-monitored-page';

// registered in main.ts, test bed never runs it
ModuleRegistry.registerModules([AllCommunityModule]);

function parameter(
  overrides: Partial<CloselyMonitoredParameterResponseDto> = {},
): CloselyMonitoredParameterResponseDto {
  return {
    sensorParameterId: 'p1',
    sensorName: 'Piezometer',
    sensorParameterName: 'Pressure',
    dasKey: 'DAS-1',
    latestReadingTimestamp: '2026-11-17T09:30:00Z',
    sensorActive: true,
    sensorParameterActive: true,
    mainExperimentName: 'Gas Path',
    ...overrides,
  };
}

const ADMIN_ANNA: DirectoryUserDto = { id: 'anna', firstName: 'Anna', lastName: 'Arnold' };
const ADMIN_BEN: DirectoryUserDto = { id: 'ben', firstName: 'Ben', lastName: 'Berger' };

function monteisAdmins(...selected: DirectoryUserDto[]): RecipientCandidateDto[] {
  return [ADMIN_ANNA, ADMIN_BEN].map((user) => ({ user, selected: selected.includes(user) }));
}

describe('CloselyMonitoredPage', () => {
  let parameterApi: { findCloselyMonitoredParameters: ReturnType<typeof vi.fn> };
  let recipientApi: {
    findCloselyMonitoredRecipients: ReturnType<typeof vi.fn>;
    replaceCloselyMonitoredRecipients: ReturnType<typeof vi.fn>;
  };
  let view: { title: string | undefined };
  let workbenchRouter: { navigate: ReturnType<typeof vi.fn> };

  beforeEach(() => {
    parameterApi = { findCloselyMonitoredParameters: vi.fn() };
    recipientApi = {
      findCloselyMonitoredRecipients: vi.fn(() => of(monteisAdmins())),
      replaceCloselyMonitoredRecipients: vi.fn(() => of(monteisAdmins())),
    };
    view = { title: undefined };
    workbenchRouter = { navigate: vi.fn(() => Promise.resolve(true)) };
  });

  function render(...parameters: CloselyMonitoredParameterResponseDto[]): Promise<PageView> {
    return renderAnswering(of(parameters));
  }

  async function renderAnswering(
    response: Observable<CloselyMonitoredParameterResponseDto[]>,
  ): Promise<PageView> {
    parameterApi.findCloselyMonitoredParameters.mockReturnValue(response);
    TestBed.configureTestingModule({
      imports: [CloselyMonitoredPage],
      providers: [
        provideTranslateService(),
        { provide: WorkbenchView, useValue: view },
        { provide: WorkbenchRouter, useValue: workbenchRouter },
        { provide: CloselyMonitoredParameterControllerService, useValue: parameterApi },
        { provide: RecipientControllerService, useValue: recipientApi },
      ],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', translationsEN);
    translate.use('en');
    const fixture = TestBed.createComponent(CloselyMonitoredPage);
    await fixture.whenStable();
    return new PageView(fixture);
  }

  it('names a row by sensor and parameter, or by the DAS key without a parameter name, sorted ascending', async () => {
    const page = await render(
      parameter({ sensorParameterId: 'p1', sensorName: 'Tiltmeter', sensorParameterName: 'X' }),
      parameter({
        sensorParameterId: 'p2',
        sensorName: 'Piezometer',
        sensorParameterName: undefined,
        dasKey: 'DAS-7',
      }),
      parameter({ sensorParameterId: 'p3', sensorName: 'extensometer', sensorParameterName: 'A' }),
    );

    await page.rowsShown(3);
    expect(page.column('sensorParameter')).toEqual(['DAS-7', 'extensometer – A', 'Tiltmeter – X']);
  });
  it('loads every closely monitored parameter', async () => {
    await render(parameter());

    expect(parameterApi.findCloselyMonitoredParameters).toHaveBeenCalledTimes(1);
  });

  it('titles the tab Closely monitored', async () => {
    await render(parameter());

    await vi.waitFor(() => expect(view.title).toBe('Closely monitored'));
  });

  it('shows the heading and the column titles, without a filter row', async () => {
    const page = await render(parameter());

    await page.rowsShown(1);
    expect(page.text()).toContain('Sensors closely monitored');
    expect(page.headers()).toEqual(['Sensor Name', 'Experiment', 'Last measurement', 'Details']);
    expect(page.hasFilterRow()).toBe(false);
  });

  it('shows the main experiment, or - without one', async () => {
    const page = await render(
      parameter({ sensorParameterId: 'p1', sensorName: 'A', mainExperimentName: 'Alpha' }),
      parameter({ sensorParameterId: 'p2', sensorName: 'B', mainExperimentName: undefined }),
    );

    await page.rowsShown(2);
    expect(page.column('mainExperiment')).toEqual(['Alpha', '-']);
  });

  it('shows the timestamp of the last measurement without colour, or - without a reading', async () => {
    const page = await render(
      parameter({
        sensorParameterId: 'p1',
        sensorName: 'A',
        latestReadingTimestamp: '2026-11-17T09:30:00Z',
      }),
      parameter({ sensorParameterId: 'p2', sensorName: 'B', latestReadingTimestamp: undefined }),
    );

    await page.rowsShown(2);
    const [withReading, withoutReading] = page.column('latestReading');
    expect(withReading).toMatch(/^Nov 17, 2026, \d{1,2}:30:00\s?[AP]M$/);
    expect(withoutReading).toBe('-');
    expect(page.measurementStateClasses()).toEqual([[], []]);
  });

  it('sorts by experiment when its header is clicked', async () => {
    const page = await render(
      parameter({ sensorParameterId: 'p1', sensorName: 'A', mainExperimentName: 'gamma' }),
      parameter({ sensorParameterId: 'p2', sensorName: 'B', mainExperimentName: 'Alpha' }),
      parameter({ sensorParameterId: 'p3', sensorName: 'C', mainExperimentName: 'Beta' }),
    );
    await page.rowsShown(3);

    await page.sortBy('mainExperiment');

    expect(page.column('mainExperiment')).toEqual(['Alpha', 'Beta', 'gamma']);
  });

  it('sorts by last measurement when its header is clicked', async () => {
    const page = await render(
      parameter({
        sensorParameterId: 'p1',
        sensorName: 'A',
        latestReadingTimestamp: '2026-11-17T09:00:00Z',
      }),
      parameter({
        sensorParameterId: 'p2',
        sensorName: 'B',
        latestReadingTimestamp: '2026-11-15T09:00:00Z',
      }),
      parameter({
        sensorParameterId: 'p3',
        sensorName: 'C',
        latestReadingTimestamp: '2026-11-16T09:00:00Z',
      }),
    );
    await page.rowsShown(3);

    await page.sortBy('latestReading');

    expect(page.column('sensorParameter')).toEqual([
      'B – Pressure',
      'C – Pressure',
      'A – Pressure',
    ]);
  });

  it('sorts by last measurement in time order, whatever the offset of the timestamp', async () => {
    const page = await render(
      parameter({
        sensorParameterId: 'p1',
        sensorName: 'A',
        latestReadingTimestamp: '2026-11-17T06:00:00Z',
      }),
      parameter({
        sensorParameterId: 'p2',
        sensorName: 'B',
        latestReadingTimestamp: '2026-11-17T09:00:00+05:00',
      }),
      parameter({
        sensorParameterId: 'p3',
        sensorName: 'C',
        latestReadingTimestamp: '2026-11-16T09:00:00Z',
      }),
    );
    await page.rowsShown(3);

    await page.sortBy('latestReading');

    expect(page.column('sensorParameter')).toEqual([
      'C – Pressure',
      'B – Pressure',
      'A – Pressure',
    ]);
  });

  it('sorts by sensor name descending when its header is clicked', async () => {
    const page = await render(
      parameter({ sensorParameterId: 'p1', sensorName: 'B' }),
      parameter({ sensorParameterId: 'p2', sensorName: 'A' }),
      parameter({ sensorParameterId: 'p3', sensorName: 'C' }),
    );
    await page.rowsShown(3);

    await page.sortBy('sensorParameter');

    expect(page.column('sensorParameter')).toEqual([
      'C – Pressure',
      'B – Pressure',
      'A – Pressure',
    ]);
  });

  it('tags a row inactive when its sensor or its parameter is inactive', async () => {
    const page = await render(
      parameter({ sensorParameterId: 'p1', sensorName: 'A', sensorActive: false }),
      parameter({ sensorParameterId: 'p2', sensorName: 'B', sensorParameterActive: false }),
      parameter({ sensorParameterId: 'p3', sensorName: 'C' }),
    );

    await page.rowsShown(3);
    expect(page.inactiveTags()).toEqual([true, true, false]);
  });

  it('opens the details of a DAS key in a new measurement table tab', async () => {
    const page = await render(
      parameter({ sensorParameterId: 'p1', sensorName: 'A', dasKey: 'DAS-1' }),
      parameter({ sensorParameterId: 'p2', sensorName: 'B', dasKey: 'DAS-2' }),
    );
    await page.rowsShown(2);

    await page.openDetails(1);

    expect(workbenchRouter.navigate).toHaveBeenCalledWith(
      [
        '/measurements-table',
        {
          filter: JSON.stringify({
            dasKey: { filterType: 'text', type: 'equals', filter: 'DAS-2' },
          }),
        },
      ],
      { target: 'blank' },
    );
  });

  it('enables open details with a DAS key and disables it without one', async () => {
    const page = await render(
      parameter({ sensorParameterId: 'p1', sensorName: 'A', dasKey: 'DAS-1' }),
      parameter({ sensorParameterId: 'p2', sensorName: 'B', dasKey: undefined }),
    );
    await page.rowsShown(2);

    expect(await page.openDetailsDisabled(0)).toBe(false);
    await page.closeMenu();
    expect(await page.openDetailsDisabled(1)).toBe(true);
  });

  it('shows the empty state instead of the table without closely monitored parameters', async () => {
    const page = await render();

    await vi.waitFor(() =>
      expect(page.text()).toContain('No sensor parameter is Closely monitored yet'),
    );
    expect(page.hasTable()).toBe(false);
  });

  it('preselects nobody, not even the viewer, until the list is saved', async () => {
    const page = await render(parameter());

    await vi.waitFor(async () => expect(await page.offeredRecipients()).toHaveLength(2));
    expect(await page.recipientChips()).toEqual([]);
  });

  it('shows the stored recipients as chips', async () => {
    recipientApi.findCloselyMonitoredRecipients.mockReturnValue(of(monteisAdmins(ADMIN_BEN)));

    const page = await render(parameter());

    await vi.waitFor(async () => expect(await page.recipientChips()).toEqual(['Ben Berger']));
  });

  it('says nobody gets the alarms while the list is empty', async () => {
    const page = await render(parameter());

    await vi.waitFor(() =>
      expect(page.text()).toContain(
        'No recipients: nobody gets the alarms of Closely monitored sensor parameters.',
      ),
    );
  });

  it('saves an empty list once the last recipient is removed', async () => {
    recipientApi.findCloselyMonitoredRecipients.mockReturnValue(of(monteisAdmins(ADMIN_ANNA)));
    const page = await render(parameter());
    await page.removeRecipient('Anna Arnold');

    await page.saveRecipients();

    expect(recipientApi.replaceCloselyMonitoredRecipients).toHaveBeenCalledWith({ userIds: [] });
  });

  it('keeps the recipients editable without closely monitored parameters', async () => {
    const page = await render();
    await vi.waitFor(() =>
      expect(page.text()).toContain('No sensor parameter is Closely monitored yet'),
    );

    await page.addRecipient('Ben Berger');
    await page.saveRecipients();

    expect(recipientApi.replaceCloselyMonitoredRecipients).toHaveBeenCalledWith({
      userIds: ['ben'],
    });
  });

  it('shows an inline error when the parameters cannot be loaded', async () => {
    const page = await renderAnswering(throwError(() => new HttpErrorResponse({ status: 500 })));

    await vi.waitFor(() => expect(page.hasInlineError()).toBe(true));
    expect(page.hasTable()).toBe(false);
  });
});

class PageView {
  private readonly element: HTMLElement;
  private readonly loader;

  constructor(fixture: ComponentFixture<CloselyMonitoredPage>) {
    this.element = fixture.nativeElement as HTMLElement;
    this.loader = TestbedHarnessEnvironment.loader(fixture);
  }

  async offeredRecipients(): Promise<string[]> {
    const select = await this.loader.getHarness(MatSelectHarness);
    await select.open();
    const options = await select.getOptions();
    const texts = await Promise.all(options.map((option) => option.getText()));
    await select.close();
    return texts;
  }

  async addRecipient(name: string): Promise<void> {
    const select = await this.loader.getHarness(MatSelectHarness);
    await select.open();
    await select.clickOptions({ text: new RegExp(`^${name}`) });
  }

  async recipientChips(): Promise<string[]> {
    const chips = await this.loader.getAllHarnesses(MatChipHarness);
    return Promise.all(chips.map((chip) => chip.getText()));
  }

  async removeRecipient(text: string): Promise<void> {
    const chip = await this.loader.getHarness(MatChipHarness.with({ text }));
    await chip.remove();
  }

  async saveRecipients(): Promise<void> {
    const button = await this.loader.getHarness(MatButtonHarness.with({ text: 'Save recipients' }));
    await button.click();
  }

  async rowsShown(count: number): Promise<void> {
    await vi.waitFor(() => {
      expect(this.rows()).toHaveLength(count);
      // angular cell renderers fill cells a tick after ag-grid adds rows
      expect(this.column('sensorParameter')).not.toContain('');
    });
  }

  column(colId: string): string[] {
    return this.rows().map((row) => this.cell(row, colId).textContent?.trim() ?? '');
  }

  headers(): string[] {
    return [...this.element.querySelectorAll<HTMLElement>('.ag-header-cell[col-id]')].map(
      (header) => header.querySelector('.ag-header-cell-text')?.textContent?.trim() ?? '',
    );
  }

  measurementStateClasses(): string[][] {
    return this.rows().map((row) =>
      [...this.cell(row, 'latestReading').classList].filter((c) =>
        c.startsWith('measurement-state'),
      ),
    );
  }

  inactiveTags(): boolean[] {
    return this.rows().map(
      (row) => this.cell(row, 'sensorParameter').querySelector('[data-testid="inactive"]') !== null,
    );
  }

  async sortBy(colId: string): Promise<void> {
    const before = this.column('sensorParameter');
    this.element
      .querySelector<HTMLElement>(`.ag-header-cell[col-id="${colId}"] .ag-header-cell-label`)!
      .click();
    await vi.waitFor(() => expect(this.column('sensorParameter')).not.toEqual(before));
  }

  async openDetails(rowIndex: number): Promise<void> {
    (await this.openDetailsItem(rowIndex)).click();
  }

  async openDetailsDisabled(rowIndex: number): Promise<boolean> {
    return (await this.openDetailsItem(rowIndex)).disabled;
  }

  async closeMenu(): Promise<void> {
    document.querySelector<HTMLElement>('.cdk-overlay-backdrop')?.click();
    await vi.waitFor(() => expect(document.querySelector('[mat-menu-item]')).toBeNull());
  }

  private async openDetailsItem(rowIndex: number): Promise<HTMLButtonElement> {
    this.cell(this.rows()[rowIndex], 'actions')
      .querySelector<HTMLElement>('button[aria-label="Row actions"]')!
      .click();
    return vi.waitFor(() => {
      const item = [...document.querySelectorAll<HTMLButtonElement>('[mat-menu-item]')].find(
        (button) => button.textContent?.includes('Open details'),
      );
      if (!item) throw new Error('open details menu item not shown');
      return item;
    });
  }

  text(): string {
    return this.element.textContent ?? '';
  }

  hasFilterRow(): boolean {
    return this.element.querySelector('.ag-header-row-filter') !== null;
  }

  hasInlineError(): boolean {
    return this.element.querySelector('app-inline-error') !== null;
  }

  hasTable(): boolean {
    return this.element.querySelector('app-table') !== null;
  }

  // ag-grid appends rendered rows in any order, row-index is their display position
  private rows(): HTMLElement[] {
    return [...this.element.querySelectorAll<HTMLElement>('.ag-row[row-index]')].sort(
      (a, b) => Number(a.getAttribute('row-index')) - Number(b.getAttribute('row-index')),
    );
  }

  private cell(row: HTMLElement, colId: string): HTMLElement {
    return row.querySelector<HTMLElement>(`[col-id="${colId}"]`)!;
  }
}
