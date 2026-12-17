import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ICellRendererAngularComp } from 'ag-grid-angular';
import { ICellRendererParams } from 'ag-grid-community';
import { highlightTextHtml } from './highlight-search.util';

export interface HighlightTextCellParams extends ICellRendererParams {
  getSearchQuery?: () => string | undefined;
  getDisplayText?: (params: ICellRendererParams) => string;
}

@Component({
  selector: 'app-highlight-text-cell',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span [innerHTML]="html()"></span>`,
  styles: [
    `
      :host ::ng-deep mark.search-highlight {
        background-color: #ffe58f;
        color: inherit;
        padding: 0 1px;
        border-radius: 2px;
      }
    `,
  ],
})
export class HighlightTextCellRenderer implements ICellRendererAngularComp {
  readonly html = signal('');

  agInit(params: HighlightTextCellParams): void {
    this.render(params);
  }

  refresh(params: HighlightTextCellParams): boolean {
    this.render(params);
    return true;
  }

  private render(params: HighlightTextCellParams): void {
    const displayText = params.getDisplayText
      ? params.getDisplayText(params)
      : params.valueFormatted != null
        ? String(params.valueFormatted)
        : params.value != null
          ? String(params.value)
          : '';
    this.html.set(highlightTextHtml(displayText, params.getSearchQuery?.()));
  }
}
