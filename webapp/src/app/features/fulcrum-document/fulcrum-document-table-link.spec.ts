import { describe, expect, it } from 'vitest';
import {
  experimentKeywordFilterModel,
  fulcrumDocumentTableLink,
} from './fulcrum-document-table-link';

describe('fulcrum document table link', () => {
  it('filters the keywords column to the keyword of one experiment', () => {
    expect(fulcrumDocumentTableLink(experimentKeywordFilterModel('HG-A'))).toEqual([
      '/fulcrum-document-table',
      { filter: JSON.stringify({ keywords: { filterType: 'set', values: ['Experiment HG-A'] } }) },
    ]);
  });
});
