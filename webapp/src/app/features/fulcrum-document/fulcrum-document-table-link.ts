import { tableLink } from '@ui/table/table-link';
import { FilterModel } from 'ag-grid-community';

export function fulcrumDocumentTableLink(filterModel: FilterModel = {}): unknown[] {
  return tableLink('/fulcrum-document-table', filterModel);
}

export function experimentKeywordFilterModel(abbreviation: string): FilterModel {
  return { keywords: { filterType: 'set', values: [`Experiment ${abbreviation}`] } };
}
