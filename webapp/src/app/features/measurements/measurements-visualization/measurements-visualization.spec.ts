import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { provideOAuthClient } from 'angular-oauth2-oidc';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import MeasurementsVisualization from './measurements-visualization';

// Empty dummy tileset, so the view does not reach out to the backend under test.
const TILESET = {
  asset: { version: '1.0' },
  geometricError: 100,
  root: {
    boundingVolume: { box: [0, 0, 0, 10, 0, 0, 0, 10, 0, 0, 0, 10] },
    geometricError: 0,
    refine: 'ADD',
    children: [],
  },
};

describe('MeasurementsVisualization', () => {
  let component: MeasurementsVisualization;
  let fixture: ComponentFixture<MeasurementsVisualization>;

  const toUrl = (input: RequestInfo | URL) =>
    input instanceof Request ? input.url : input.toString();

  const fetchedUrls = () => vi.mocked(fetch).mock.calls.map(([input]) => toUrl(input));

  let currentStatus: number;

  beforeEach(() => {
    currentStatus = 200;
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const isCurrent = toUrl(input).endsWith('/api/tilesets/current');
        return Promise.resolve(
          new Response(JSON.stringify(isCurrent ? { id: 42 } : TILESET), {
            status: isCurrent ? currentStatus : 200,
            headers: { 'Content-Type': 'application/json' },
          }),
        );
      }),
    );

    TestBed.configureTestingModule({
      imports: [MeasurementsVisualization],
      providers: [WorkbenchView, provideTranslateService(), provideOAuthClient()],
    });
  });

  async function render(): Promise<void> {
    fixture = TestBed.createComponent(MeasurementsVisualization);
    component = fixture.componentInstance;
    await fixture.whenStable();
  }

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('should create', async () => {
    await render();

    expect(component).toBeTruthy();
  });

  it('loads the current tileset by its id', async () => {
    await render();

    await vi.waitFor(() =>
      expect(fetchedUrls()).toContain(`${window.location.origin}/api/tilesets/42/tileset.json`),
    );
  });

  it('shows an error when there is no tileset yet', async () => {
    currentStatus = 404;
    await render();

    await vi.waitFor(() =>
      expect(fixture.nativeElement.textContent).toContain('measurements-visualization.error'),
    );
    expect(fetchedUrls().filter((url) => url.endsWith('tileset.json'))).toEqual([]);
  });
});
