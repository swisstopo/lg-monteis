import { Component, computed, ElementRef, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { IFilterDisplayAngularComp } from 'ag-grid-angular';
import { ColDef, FilterDisplayParams, FilterHandler } from 'ag-grid-community';

import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxChange, MatCheckboxModule } from '@angular/material/checkbox';
import { MatDividerModule } from '@angular/material/divider';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';

interface SetFilterModel {
  filterType: 'set';
  values: (string | null)[];
}

interface FilterOption {
  displayName: string;
  value: string | null;
}

interface MultiSelectFilterOptions {
  valuesProvider: () => Promise<FilterOption[]>;
  /**
   * When set, a pseudo-option with this label and a `null` value is appended to the options
   * returned by valuesProvider, letting the user filter for rows where this column is blank
   * (e.g. "No Main Experiment"). Only meaningful for nullable columns.
   */
  blankOptionLabel?: string;
}

type MultiSelectFilterParams = FilterDisplayParams<any, any, SetFilterModel> &
  MultiSelectFilterOptions;

/** The filter logic, ag-grid keeps it apart from the popup component. */
export class MultiSelectFilterHandler implements FilterHandler<any, any, SetFilterModel> {
  /** Set by the popup once loaded, resolves the labels of the floating filter. */
  options: FilterOption[] = [];

  constructor(private readonly translateService: TranslateService) {}

  doesFilterPass({
    model,
    node,
    handlerParams,
  }: Parameters<FilterHandler<any, any, SetFilterModel>['doesFilterPass']>[0]): boolean {
    return model.values.includes(handlerParams.getValue(node) ?? null);
  }

  getModelAsString(model: SetFilterModel | null): string {
    if (!model?.values?.length) return '';

    const displayNameByValue = new Map(
      this.options.map((option) => [option.value, option.displayName]),
    );
    const displayNames = model.values.map(
      (value) => displayNameByValue.get(value) ?? String(value),
    );

    if (displayNames.length === 1) return displayNames[0];

    return this.translateService.translate('common.multiSelectFilter.floatingFilterSummary', {
      count: displayNames.length,
    })();
  }
}

/** The column properties for a multi select filter, to spread into a column definition. */
export function multiSelectFilter(
  translateService: TranslateService,
  options: MultiSelectFilterOptions,
): Pick<ColDef, 'filter' | 'filterParams'> {
  return {
    filter: {
      component: MultiSelectFilter,
      handler: () => new MultiSelectFilterHandler(translateService),
    },
    // the popup has its own buttons, without this ag-grid adds the table's default ones
    filterParams: { ...options, buttons: [] },
  };
}

function comparable(value: unknown): unknown {
  return typeof value === 'string' ? value.toLowerCase() : (value ?? null);
}

@Component({
  selector: 'app-multi-select-filter',
  imports: [
    FormsModule,
    MatMenuModule,
    MatButtonModule,
    MatCheckboxModule,
    MatIconModule,
    MatDividerModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    TranslatePipe,
  ],
  templateUrl: './multi-select-filter.html',
  styleUrls: ['./multi-select-filter.scss'],
})
export class MultiSelectFilter implements IFilterDisplayAngularComp<any, any, SetFilterModel> {
  readonly filterOptionsContainer = viewChild<ElementRef<HTMLDivElement>>('filterOptions');

  private params!: MultiSelectFilterParams;

  readonly isLoading = signal(true);
  readonly hasError = signal(false);
  readonly showFilter = signal(false);
  searchText = signal('');
  readonly filterOptions = signal<FilterOption[]>([]);
  readonly selectedValues = signal<Set<string | null>>(new Set());
  private readonly comparableSelection = computed(
    () => new Set([...this.selectedValues()].map(comparable)),
  );

  readonly filteredOptions = computed(() => {
    const searchString = this.searchText().toLowerCase();
    const options = this.filterOptions();

    if (!searchString) return options;
    return options.filter((option) => option.displayName.toLowerCase().includes(searchString));
  });

  readonly isAllSelected = computed(() => {
    const optionsCount = this.filterOptions().length;
    return optionsCount > 0 && this.selectedValues().size === optionsCount;
  });

  readonly isIndeterminate = computed(() => {
    const size = this.selectedValues().size;
    return size > 0 && !this.isAllSelected();
  });

  agInit(params: MultiSelectFilterParams): void {
    this.params = params;
    this.restoreAppliedModel();
    this.hasError.set(false);

    // Check for the required function
    if (typeof params.valuesProvider !== 'function') {
      console.error(
        "AG Grid Filter Error: 'valuesProvider' function not supplied in filterParams.",
      );
      this.hasError.set(true);
      return;
    }

    this.isLoading.set(true);

    // Call the function to get the data
    params
      .valuesProvider()
      .then((options) => {
        const blankOptionLabel = params.blankOptionLabel;
        this.filterOptions.set(
          blankOptionLabel
            ? [...(options || []), { displayName: blankOptionLabel, value: null }]
            : options || [],
        );
        // URL model may arrive before the options
        this.selectedValues.update((values) => this.withOptionSpelling(values));
        this.initialValues = this.withOptionSpelling(this.initialValues);
      })
      .catch((error) => {
        console.error("AG Grid Filter Error: 'valuesProvider' failed.", error);
        this.hasError.set(true);
      })
      .finally(() => {
        this.isLoading.set(false);
        // Check if the scrollbar is visible AFTER the options have been rendered.
        this.clearAndCheckFilter();
      });
  }

  public clearAndCheckFilter(): void {
    setTimeout(() => {
      const el = this.filterOptionsContainer()?.nativeElement;
      if (el) {
        // Check if a vertical scrollbar is present
        this.showFilter.set(el.scrollHeight > el.clientHeight);
      }
    });
  }

  // the result only counts when the column definition changed: start over with the new options
  refresh(params: MultiSelectFilterParams): boolean {
    this.params = params;
    this.restoreAppliedModel();
    return false;
  isFilterActive(): boolean {
    return this.selectedValues().size > 0;
  }

  doesFilterPass(params: IDoesFilterPassParams): boolean {
    const selected = this.comparableSelection();
    const value: unknown = this.params.getValue(params.node);
    const values: unknown[] = Array.isArray(value) ? value : [value];
    if (values.length === 0) return selected.has(null);
    return values.some((element) => selected.has(comparable(element)));
  }

  getModel(): SetFilterModel | null {
    const selected = this.selectedValues();
    if (selected.size === 0) return null;

    return {
      filterType: 'set',
      values: Array.from(selected),
    };
  }

  getModelAsString(model: SetFilterModel | null): string {
    if (!model?.values?.length) return '';

    const displayNameByValue = new Map(
      this.filterOptions().map((option) => [option.value, option.displayName]),
    );
    const displayNames = model.values.map(
      (value) => displayNameByValue.get(value) ?? String(value),
    );

    if (displayNames.length === 1) return displayNames[0];

    return this.translateService.translate('common.multiSelectFilter.floatingFilterSummary', {
      count: displayNames.length,
    })();
  }

  setModel(model: SetFilterModel | null): void {
    const newSet = this.withOptionSpelling(new Set(model?.values ?? []));
    this.selectedValues.set(newSet);
    this.initialValues = new Set(newSet);
  }

  // hand-written link may differ in case, checkbox must still show ticked
  private withOptionSpelling(values: Set<string | null>): Set<string | null> {
    const optionByComparable = new Map(
      this.filterOptions().map((option) => [comparable(option.value), option.value]),
    );
    return new Set([...values].map((value) => optionByComparable.get(comparable(value)) ?? value));
  }

  private closePopup(): void {
    this.searchText.set('');
    this.params.api.hidePopupMenu();
  }

  private restoreAppliedModel(): void {
    this.selectedValues.set(new Set(this.params.model?.values));
  }

  onApplyClick(): void {
    const values = Array.from(this.selectedValues());
    this.params.onModelChange(values.length ? { filterType: 'set', values } : null);
    this.closePopup();
  }

  onCancelClick(): void {
    this.restoreAppliedModel();
    this.closePopup();
  }

  afterGuiAttached(): void {
    this.restoreAppliedModel();
    this.searchText.set('');
    this.clearAndCheckFilter();
  }

  onValueChanged(value: string | null, event: MatCheckboxChange) {
    this.selectedValues.update((currentSet) => {
      const newSet = new Set(currentSet);
      if (event.checked) {
        newSet.add(value);
      } else {
        newSet.delete(value);
      }
      return newSet;
    });
  }

  onAllChanged(event: MatCheckboxChange): void {
    if (event.checked) {
      const allValues = this.filterOptions().map((o) => o.value);
      this.selectedValues.set(new Set(allValues));
    } else {
      this.selectedValues.set(new Set());
    }
  }
}
