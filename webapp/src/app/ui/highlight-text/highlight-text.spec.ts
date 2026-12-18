import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { HighlightTextCellParams, HighlightTextCellRenderer } from './highlight-text';

function cellParams(overrides: Partial<HighlightTextCellParams>): HighlightTextCellParams {
  return overrides as HighlightTextCellParams;
}

describe('HighlightTextCellRenderer', () => {
  let renderer: HighlightTextCellRenderer;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [HighlightTextCellRenderer],
    });
    renderer = TestBed.inject(HighlightTextCellRenderer);
  });

  it('splits cell value into highlighted segments on agInit and refresh', () => {
    renderer.agInit(
      cellParams({
        value: 'Alpine ridge',
        getSearchQuery: () => 'alpine',
      }),
    );

    expect(renderer.segments()).toEqual([
      { text: 'Alpine', highlight: true },
      { text: ' ridge', highlight: false },
    ]);

    const refreshed = renderer.refresh(
      cellParams({
        value: 'Alpine ridge',
        valueFormatted: 'Formatted ridge',
        getSearchQuery: () => 'ridge',
      }),
    );

    expect(refreshed).toBe(true);
    expect(renderer.segments()).toEqual([
      { text: 'Formatted ', highlight: false },
      { text: 'ridge', highlight: true },
    ]);
  });

  it('prefers getDisplayText over valueFormatted and value', () => {
    renderer.agInit(
      cellParams({
        value: 'ACTIVE',
        valueFormatted: 'Ignored',
        getDisplayText: () => 'Active experiment',
        getSearchQuery: () => 'active',
      }),
    );

    expect(renderer.segments()).toEqual([
      { text: 'Active', highlight: true },
      { text: ' experiment', highlight: false },
    ]);
  });
});
