import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import Table from '@ui/table/table';
import { TablePage } from './table-page';

@Component({
  selector: 'app-test-page',
  imports: [TablePage, Table],
  template: `
    <app-table-page>
      <div style="height: 50px; flex: none"></div>
      <app-table fill [rows]="rows" [columns]="[{ field: 'id' }]" [getRowId]="getRowId" />
    </app-table-page>
  `,
})
class TestPage {
  rows = Array.from({ length: 100 }, (_, id) => ({ id }));
  getRowId = (row: { id: number }) => String(row.id);
}

// the workbench puts a routed page into a grid
@Component({
  imports: [TestPage],
  template: '<div style="display: grid; height: 600px"><app-test-page /></div>',
})
class TestWorkbench {}

describe('TablePage', () => {
  it('fills the space below the controls with the table, which scrolls its rows', async () => {
    const fixture = TestBed.createComponent(TestWorkbench);
    await fixture.whenStable();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('app-table-page')?.clientHeight).toBe(600);
    // 600px - 2 * 2rem padding - 50px controls
    expect(element.querySelector('app-table')?.clientHeight).toBe(486);
    expect(element.querySelector('ag-grid-angular')?.clientHeight).toBe(486);
  });
});
