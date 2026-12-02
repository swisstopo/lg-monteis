import { Directive, input, signal, WritableSignal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { UrlSegment } from '@angular/router';
import {
  WorkbenchNavigationExtras,
  WorkbenchRouterLinkDirective,
  WorkbenchService,
  WorkbenchView,
} from '@scion/workbench';
import { RouteButton } from '@ui/buttons/route-button/route-button';
import { describe, expect, it } from 'vitest';

/** Stands in for wbRouterLink, which needs a running SCION workbench; exposes what it navigates. */
@Directive({ selector: '[wbRouterLink]' })
class RouterLinkStub {
  commands = input.required<unknown[]>({ alias: 'wbRouterLink' });
  extras = input<WorkbenchNavigationExtras>({}, { alias: 'wbRouterLinkExtras' });
}

const FILTER = '{"key":{"filterType":"text","type":"equals","filter":"DAS-1"}}';

function view(id: string, ...segments: UrlSegment[]): WorkbenchView {
  return { id, navigation: signal({ path: segments }) } as unknown as WorkbenchView;
}

async function render(
  route: string[],
  views: WritableSignal<WorkbenchView[]>,
): Promise<{ fixture: ComponentFixture<RouteButton>; link: () => RouterLinkStub }> {
  TestBed.configureTestingModule({
    imports: [RouteButton],
    providers: [{ provide: WorkbenchService, useValue: { views } }],
  });
  TestBed.overrideComponent(RouteButton, {
    remove: { imports: [WorkbenchRouterLinkDirective] },
    add: { imports: [RouterLinkStub] },
  });
  const fixture = TestBed.createComponent(RouteButton);
  fixture.componentRef.setInput('route', route);
  fixture.componentRef.setInput('label', 'Table');
  await fixture.whenStable();
  const link = (): RouterLinkStub =>
    fixture.debugElement
      .query((el) => !!el.injector.get(RouterLinkStub, null))
      .injector.get(RouterLinkStub);
  return { fixture, link };
}

describe('RouteButton', () => {
  // review of #343: filter a table, switch tab, menu => filter gone
  it('navigates an open view by id to the url it has, so its filter stays', async () => {
    const table = view('view.1', new UrlSegment('measurements-table', { filter: FILTER }));
    const { link } = await render(['/measurements-table'], signal([table]));

    expect(link().commands()).toEqual(['/', 'measurements-table', { filter: FILTER }]);
    expect(link().extras()).toEqual({ target: 'view.1' });
  });

  it('keeps an open view without params as it is', async () => {
    const table = view('view.1', new UrlSegment('measurements-table', {}));
    const { link } = await render(['/measurements-table'], signal([table]));

    expect(link().commands()).toEqual(['/', 'measurements-table', {}]);
    expect(link().extras()).toEqual({ target: 'view.1' });
  });

  it('opens the route when no view with its path is open', async () => {
    const sensors = view('view.1', new UrlSegment('sensor-table', {}));
    const { link } = await render(['/measurements-table'], signal([sensors]));

    expect(link().commands()).toEqual(['/measurements-table']);
    expect(link().extras()).toEqual({});
  });

  it('does not match a view whose path only starts with the route', async () => {
    const details = view(
      'view.1',
      new UrlSegment('measurements-table', {}),
      new UrlSegment('details', {}),
    );
    const { link } = await render(['/measurements-table'], signal([details]));

    expect(link().commands()).toEqual(['/measurements-table']);
    expect(link().extras()).toEqual({});
  });

  it('follows views opened and closed after rendering', async () => {
    const views = signal<WorkbenchView[]>([]);
    const { fixture, link } = await render(['/measurements-table'], views);

    views.set([view('view.2', new UrlSegment('measurements-table', { filter: FILTER }))]);
    await fixture.whenStable();
    expect(link().extras()).toEqual({ target: 'view.2' });

    views.set([]);
    await fixture.whenStable();
    expect(link().commands()).toEqual(['/measurements-table']);
    expect(link().extras()).toEqual({});
  });
});
