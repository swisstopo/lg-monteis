import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Layout of a page that is one `<app-table fill>` with controls above it. */
@Component({
  selector: 'app-table-page',
  template: '<ng-content />',
  styleUrl: './table-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TablePage {}
