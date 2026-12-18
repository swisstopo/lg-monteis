import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideTranslateService, TranslateService } from '@ngx-translate/core';
import Table from '@ui/table/table';
import {
  AllCommunityModule,
  enableDevValidations,
  GridApi,
  ModuleRegistry,
} from 'ag-grid-community';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { multiSelectFilter, MultiSelectFilterHandler } from './multi-select-filter';

describe('MultiSelectFilterHandler', () => {
  const translate = vi.fn((key: string) => signal(`translated:${key}`));
  let handler: MultiSelectFilterHandler;

  beforeEach(() => {
    handler = new MultiSelectFilterHandler({ translate } as unknown as TranslateService);
    handler.options = [
      { displayName: 'DAS-01', value: 'das-01' },
      { displayName: 'DAS-02', value: 'das-02' },
      { displayName: 'No Main Experiment', value: null },
    ];
  });

  const asString = (...values: (string | null)[]) =>
    handler.getModelAsString({ filterType: 'set', values });

  it('returns an empty string for a null model', () => {
    expect(handler.getModelAsString(null)).toBe('');
  });

  it('returns the display name for a single selected value', () => {
    expect(asString('das-01')).toBe('DAS-01');
  });

  it('shows a translated count summary for multiple selected values', () => {
    expect(asString('das-01', 'das-02')).toBe(
      'translated:common.multiSelectFilter.floatingFilterSummary',
    );
    expect(translate).toHaveBeenCalledWith('common.multiSelectFilter.floatingFilterSummary', {
      count: 2,
    });
  });

  it('resolves the blank pseudo-option to its label', () => {
    expect(asString(null)).toBe('No Main Experiment');
  });

  it('falls back to the raw value for a selection no longer present in the current options', () => {
    expect(asString('das-99')).toBe('das-99');
  });
});
  async function initWithOptions(
    options: { displayName: string; value: string | null }[],
    blankOptionLabel?: string,
  ): Promise<void> {
    component.agInit({
      valuesProvider: () => Promise.resolve(options),
      blankOptionLabel,
    } as Parameters<MultiSelectFilter['agInit']>[0]);
    await flushPromises();
  }

  describe('doesFilterPass', () => {
    function initWithRowValue(value: unknown, blankOptionLabel?: string): void {
      component.agInit({
        valuesProvider: () => Promise.resolve([]),
        blankOptionLabel,
        getValue: () => value,
      } as unknown as Parameters<MultiSelectFilter['agInit']>[0]);
    }

    function passes(selected: (string | null)[]): boolean {
      component.setModel({ filterType: 'set', values: selected });
      return component.doesFilterPass({} as Parameters<MultiSelectFilter['doesFilterPass']>[0]);
    }

    it('passes a row with a list when one of its values is selected', () => {
      initWithRowValue(['Experiment DI', 'Experiment FM-C']);

      expect(passes(['Experiment FM-C'])).toBe(true);
      expect(passes(['Experiment HG-A', 'Experiment DI'])).toBe(true);
      expect(passes(['Experiment HG-A'])).toBe(false);
    });

    it('treats an empty or missing list as blank', () => {
      initWithRowValue([]);
      expect(passes([null])).toBe(true);
      expect(passes(['Experiment DI'])).toBe(false);

      initWithRowValue(null);
      expect(passes([null])).toBe(true);
    });

    it('ignores case, for a list and for a single value', () => {
      initWithRowValue(['Experiment HG-A']);
      expect(passes(['experiment hg-a'])).toBe(true);

      initWithRowValue('ACTIVE');
      expect(passes(['active'])).toBe(true);
      expect(passes(['historic'])).toBe(false);
    });
  });

  describe('setModel', () => {
    it('ticks the option spelled differently than the value from the URL', async () => {
      await initWithOptions([
        { displayName: 'Experiment HG-A', value: 'Experiment HG-A' },
        { displayName: 'Experiment DI', value: 'Experiment DI' },
      ]);

      component.setModel({ filterType: 'set', values: ['experiment hg-a', 'unknown'] });

      expect([...component.selectedValues()]).toEqual(['Experiment HG-A', 'unknown']);
    });

    it('ticks the option once the options arrive after the model', async () => {
      let resolveOptions!: (options: { displayName: string; value: string }[]) => void;
      component.agInit({
        valuesProvider: () => new Promise((resolve) => (resolveOptions = resolve)),
      } as Parameters<MultiSelectFilter['agInit']>[0]);

      component.setModel({ filterType: 'set', values: ['experiment hg-a'] });
      resolveOptions([{ displayName: 'Experiment HG-A', value: 'Experiment HG-A' }]);
      await flushPromises();

      expect([...component.selectedValues()]).toEqual(['Experiment HG-A']);
    });
  });

  describe('getModelAsString', () => {
    it('returns an empty string for a null model', () => {
      expect(component.getModelAsString(null)).toBe('');
    });

describe('MultiSelectFilter in a table', () => {
  let fixture: ComponentFixture<Table>;
  let api: GridApi;
  let warn: ReturnType<typeof vi.spyOn>;

  beforeEach(async () => {
    enableDevValidations();
    ModuleRegistry.registerModules([AllCommunityModule]);
    warn = vi.spyOn(console, 'warn');
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const filter = multiSelectFilter(TestBed.inject(TranslateService), {
      valuesProvider: () =>
        Promise.resolve([
          { displayName: 'Label A', value: 'a' },
          { displayName: 'Label B', value: 'b' },
        ]),
      blankOptionLabel: 'None',
    });

    fixture = TestBed.createComponent(Table);
    fixture.componentRef.setInput('rows', [{ id: 'a' }, { id: 'b' }, { id: null }]);
    fixture.componentRef.setInput('columns', [{ field: 'id', ...filter }]);
    fixture.componentRef.setInput('getRowId', (row: { id: string | null }) => String(row.id));
    fixture.componentInstance.gridReady.subscribe((gridApi) => (api = gridApi));
    await fixture.whenStable();
    await vi.waitFor(() => expect(api.getDisplayedRowCount()).toBe(3));
  });

  afterEach(() => vi.restoreAllMocks());

  const popup = () => document.querySelector<HTMLElement>('.ag-filter-menu');
  const open = async () => {
    api.showColumnFilter('id');
    await vi.waitFor(() => expect(popup()?.querySelectorAll('mat-checkbox')).toHaveLength(4));
  };
  const toggle = (label: string) =>
    [...popup()!.querySelectorAll('mat-checkbox')]
      .find((checkbox) => checkbox.textContent?.trim() === label)!
      .querySelector('input')!
      .click();
  const clickButton = (name: string) =>
    [...popup()!.querySelectorAll('button')]
      .find((button) => button.textContent?.trim() === `common.multiSelectFilter.${name}`)!
      .click();
  const shownIds = () => {
    const ids: unknown[] = [];
    api.forEachNodeAfterFilter((node) => ids.push(node.data.id));
    return ids;
  };
  const floatingText = () =>
    fixture.nativeElement.querySelector('.ag-floating-filter input')?.value as string;

  it('filters the rows on apply and shows the label under the header', async () => {
    await open();
    toggle('Label A');
    expect(shownIds()).toHaveLength(3);
    clickButton('apply');

    await vi.waitFor(() => expect(shownIds()).toEqual(['a']));
    expect(api.getFilterModel()).toEqual({ id: { filterType: 'set', values: ['a'] } });
    await vi.waitFor(() => expect(floatingText()).toBe('Label A'));
    expect(popup()).toBeNull();
  });

  it('finds blank values with the blank option', async () => {
    await open();
    toggle('None');
    clickButton('apply');

    await vi.waitFor(() => expect(shownIds()).toEqual([null]));
  });

  it('drops the changes on cancel and removes the filter when nothing is selected', async () => {
    await open();
    toggle('Label A');
    clickButton('apply');
    await vi.waitFor(() => expect(shownIds()).toEqual(['a']));

    await open();
    toggle('Label B');
    clickButton('cancel');
    expect(shownIds()).toEqual(['a']);

    await open();
    toggle('Label A');
    clickButton('apply');
    await vi.waitFor(() => expect(shownIds()).toHaveLength(3));
    expect(api.getFilterModel()).toEqual({});
  });

  it('has only its own buttons and no legacy filter warning', async () => {
    await open();

    expect(popup()!.querySelectorAll('button')).toHaveLength(2);
    expect(warn.mock.calls.flat().join()).not.toMatch(/#34[3-8]/);
  });
});
