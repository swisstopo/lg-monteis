import { DatePipe } from '@angular/common';
import { TestBed } from '@angular/core/testing';
import { ExperimentControllerService } from '@core/generated';
import { provideTranslateService } from '@ngx-translate/core';
import { beforeEach, describe, expect, it } from 'vitest';
import { createColumns } from './columns';

describe('measurement columns', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideTranslateService(),
        { provide: ExperimentControllerService, useValue: {} },
      ],
    });
  });

  it('shows the experiment abbreviation right after the experiment, sortable and text-filterable', () => {
    const columns = TestBed.runInInjectionContext(() => createColumns(new DatePipe('en-US')));
    const fields = columns.map((column) => column.field);

    expect(fields.indexOf('experimentAbbreviation')).toBe(fields.indexOf('experimentName') + 1);
    expect(columns.find((column) => column.field === 'experimentAbbreviation')).toMatchObject({
      headerName: 'experiment.abbreviation.label',
      sortable: true,
      filter: 'agTextColumnFilter',
    });
  });
});
