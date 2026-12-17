import { TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { ICellRendererParams } from 'ag-grid-community';
import { describe, expect, it, vi } from 'vitest';
import { RowAction, RowActionsCellRenderer } from './row-actions-cell-renderer';

interface Row {
  abbreviation?: string;
}

const SHOW_LITERATURE: RowAction<Row> = {
  labelKey: 'showLiterature',
  disabled: ({ abbreviation }) => !abbreviation,
  tooltipKey: 'noAbbreviation',
  run: vi.fn(),
};

async function openMenu(row: Row) {
  TestBed.configureTestingModule({
    imports: [RowActionsCellRenderer],
    providers: [provideTranslateService()],
  });
  const fixture = TestBed.createComponent(RowActionsCellRenderer<Row>);
  fixture.componentInstance.agInit({
    data: row,
    actions: [SHOW_LITERATURE],
  } as unknown as ICellRendererParams<Row> & { actions: RowAction<Row>[] });
  await fixture.whenStable();
  (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('button')!.click();
  await fixture.whenStable();
  const item = document.querySelector<HTMLButtonElement>('[mat-menu-item]')!;
  // disabled item gets no pointer events, its wrapper gets the hover
  item.parentElement!.dispatchEvent(new MouseEvent('mouseenter'));
  item.dispatchEvent(new MouseEvent('mouseenter'));
  await fixture.whenStable();
  return item;
}

function shownTooltip(): string | undefined {
  return document.querySelector('.mat-mdc-tooltip')?.textContent?.trim();
}

describe('RowActionsCellRenderer', () => {
  it('explains a disabled item in a tooltip', async () => {
    const item = await openMenu({});

    expect(item.disabled).toBe(true);
    await vi.waitFor(() => expect(shownTooltip()).toBe('noAbbreviation'));
  });

  it('shows no tooltip on an enabled item', async () => {
    const item = await openMenu({ abbreviation: 'HG-A' });

    expect(item.disabled).toBe(false);
    await new Promise((resolve) => setTimeout(resolve, 100));
    expect(shownTooltip()).toBeUndefined();
  });
});
