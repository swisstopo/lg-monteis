import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ICellRendererAngularComp } from 'ag-grid-angular';
import { ICellRendererParams } from 'ag-grid-community';
import { TextSegment, splitHighlightSegments } from './highlight-search.util';

export interface HighlightTextCellParams extends ICellRendererParams {
  getSearchQuery?: () => string | undefined;
  getDisplayText?: (params: ICellRendererParams) => string;
}

@Component({
  selector: 'app-highlight-text',
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './highlight-text.html',
  styleUrl: './highlight-text.scss',
})
export class HighlightTextCellRenderer implements ICellRendererAngularComp {
  readonly segments = signal<TextSegment[]>([]);

  agInit(params: HighlightTextCellParams): void {
    this.segments.set(this.toSegments(params));
  }

  refresh(params: HighlightTextCellParams): boolean {
    this.segments.set(this.toSegments(params));
    return true;
  }

  private toSegments(params: HighlightTextCellParams): TextSegment[] {
    const text =
      params.getDisplayText?.(params) ?? String(params.valueFormatted ?? params.value ?? '');
    return splitHighlightSegments(text, params.getSearchQuery?.());
  }
}
