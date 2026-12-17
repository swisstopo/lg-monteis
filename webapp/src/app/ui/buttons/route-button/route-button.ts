import { Component, computed, inject, input } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import {
  Commands,
  WorkbenchNavigationExtras,
  WorkbenchRouterLinkDirective,
  WorkbenchService,
  WorkbenchView,
} from '@scion/workbench';

interface Link {
  commands: Commands;
  extras: WorkbenchNavigationExtras;
}

/** `['/measurements-table']` => `measurements-table` */
function pathOfRoute(route: string[]): string {
  return route.join('/').replace(/^\/+/, '');
}

/** the view's path without its matrix params, e.g. `measurements-table` */
function pathOfView(view: WorkbenchView): string | undefined {
  return view
    .navigation()
    ?.path.map((segment) => segment.path)
    .join('/');
}

/** navigates the view to the url it already has, matrix params included: only activates it */
function linkToOpenView(view: WorkbenchView): Link {
  const segments = view.navigation()?.path ?? [];
  const commands = segments.flatMap((segment) => [segment.path, segment.parameters]);
  return { commands: ['/', ...commands], extras: { target: view.id } };
}

/**
 * Menu entry. If the route's view is already open, the entry shows that view as it is, like
 * clicking its tab. The link's default target (auto) would navigate it to the bare route
 * instead and drop its matrix params, e.g. a table's filter.
 */
@Component({
  selector: 'app-route-button',
  imports: [WorkbenchRouterLinkDirective, MatButton, MatIcon],
  templateUrl: './route-button.html',
  styles: ':host { display: block; }',
})
export class RouteButton {
  route = input.required<string[]>();
  icon = input<string | null>(null);
  label = input.required<string>();

  private readonly workbench = inject(WorkbenchService);

  protected readonly link = computed<Link>(() => {
    const path = pathOfRoute(this.route());
    const openView = this.workbench.views().find((view) => pathOfView(view) === path);
    return openView ? linkToOpenView(openView) : { commands: this.route(), extras: {} };
  });
}
