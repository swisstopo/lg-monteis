import { TestBed } from '@angular/core/testing';
import { FulcrumDocumentResponseDto } from '@core/generated';
import { FulcrumDocumentFileName } from '@features/fulcrum-document/fulcrum-document-file-name/fulcrum-document-file-name';
import { fulcrumDocument } from '@features/fulcrum-document/testing/fulcrum-document-fixtures';
import { provideTranslateService } from '@ngx-translate/core';
import { MultiSelectFilter } from '@ui/filters/multi-select-filter/multi-select-filter';
import { TableColumn } from '@ui/table/table.types';
import { ValueFormatterParams } from 'ag-grid-community';
import { beforeEach, describe, expect, it } from 'vitest';
import { createColumns } from './columns';

describe('fulcrum document columns', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
  });

  function columns(
    documents: FulcrumDocumentResponseDto[] = [],
  ): TableColumn<FulcrumDocumentResponseDto>[] {
    return TestBed.runInInjectionContext(() => createColumns(() => Promise.resolve(documents)));
  }

  function keywordsColumn(documents: FulcrumDocumentResponseDto[] = []) {
    return columns(documents).find((column) => column.field === 'keywords')!;
  }

  it('shows the file name, then number, title, authors, year, category and keywords', () => {
    const shown = columns();

    expect(shown.map((column) => column.field)).toEqual([
      'file.fileName',
      'number',
      'title',
      'authors',
      'year',
      'category',
      'keywords',
    ]);
    expect(shown[0].cellRenderer).toBe(FulcrumDocumentFileName);
  });

  it('lists the experiment keywords first, each group in its own order', () => {
    const column = keywordsColumn();

    const shown = (column.valueFormatter as (params: ValueFormatterParams) => string)({
      value: ['hydrogeology', 'Experiment FM-C', 'gas', 'Experiment DI'],
    } as ValueFormatterParams);

    expect(shown).toBe('Experiment FM-C, Experiment DI, hydrogeology, gas');
  });

  it('cannot be sorted by keywords', () => {
    expect(keywordsColumn().sortable).toBe(false);
  });

  it('offers the distinct keywords of the documents as filter options, sorted', async () => {
    const column = keywordsColumn([
      fulcrumDocument({ keywords: ['gas', 'Experiment HG-A'] }),
      fulcrumDocument({ keywords: ['Experiment HG-A', 'Experiment DI'] }),
      fulcrumDocument({ keywords: [] }),
    ]);

    expect(column.filter.component).toBe(MultiSelectFilter);
    await expect(column.filterParams.valuesProvider()).resolves.toEqual([
      { displayName: 'Experiment DI', value: 'Experiment DI' },
      { displayName: 'Experiment HG-A', value: 'Experiment HG-A' },
      { displayName: 'gas', value: 'gas' },
    ]);
  });
});
