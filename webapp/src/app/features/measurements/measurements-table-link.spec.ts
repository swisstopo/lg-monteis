import { describe, expect, it } from 'vitest';
import { experimentFilterModel, measurementsTableLink } from './measurements-table-link';

describe('measurements table link', () => {
  it('filters the experiment column to one experiment, by name', () => {
    expect(measurementsTableLink(experimentFilterModel('Gas Path'))).toEqual([
      '/measurements-table',
      { filter: JSON.stringify({ experimentName: { filterType: 'set', values: ['Gas Path'] } }) },
    ]);
  });
});
