import { Component, input, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { PermissionsService } from '@core/auth/permissions.service';
import { ExperimentControllerService, ExperimentResponseDto } from '@core/generated';
import { provideTranslateService, TranslateService } from '@ngx-translate/core';
import translationsEN from '@public/i18n/en.json';
import { RouteButton } from '@ui/buttons/route-button/route-button';
import { of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';
import MonitoringMenu from './monitoring-menu';

// RouteButton's workbench router link needs a running SCION workbench
@Component({
  selector: 'app-route-button',
  template: '{{ route().join("/") }} {{ label() }}',
})
class RouteButtonStub {
  route = input.required<string[]>();
  icon = input<string | null>(null);
  label = input.required<string>();
}

async function render(
  experiments: Partial<ExperimentResponseDto>[],
  canWriteAllExperiments = false,
) {
  const api = { getAllExperiments: vi.fn(() => of(experiments)) };
  TestBed.configureTestingModule({
    imports: [MonitoringMenu],
    providers: [
      provideTranslateService({ lang: 'en' }),
      { provide: ExperimentControllerService, useValue: api },
      {
        provide: PermissionsService,
        useValue: { canWriteAllExperiments: signal(canWriteAllExperiments) },
      },
    ],
  });
  TestBed.overrideComponent(MonitoringMenu, {
    remove: { imports: [RouteButton] },
    add: { imports: [RouteButtonStub] },
  });

  TestBed.inject(TranslateService).setTranslation('en', translationsEN);

  const fixture = TestBed.createComponent(MonitoringMenu);
  await fixture.whenStable();
  fixture.detectChanges();
  return { element: fixture.nativeElement as HTMLElement, api };
}

describe('MonitoringMenu', () => {
  it('lists the experiments the user may write', async () => {
    const { api } = await render([]);

    expect(api.getAllExperiments).toHaveBeenCalledWith('WRITE');
  });

  it('shows one notifications entry per experiment, in the order they come', async () => {
    const { element } = await render([
      { id: 'b', name: 'Bentonite' },
      { id: 'g', name: 'Gas Path' },
    ]);

    const entries = [
      ...element.querySelectorAll('[data-testid="monitoring-menu-notifications-entry"]'),
    ].map((entry) => entry.textContent?.trim());
    expect(entries).toEqual([
      '/monitoring/b Notifications – Bentonite',
      '/monitoring/g Notifications – Gas Path',
    ]);
  });

  it('shows the closely monitored entry above the notifications section to an admin', async () => {
    const { element } = await render([{ id: 'b', name: 'Bentonite' }], true);

    const entry = element.querySelector('[data-testid="monitoring-menu-closely-monitored-entry"]');
    expect(entry?.textContent?.trim()).toBe('/monitoring/closely-monitored Closely monitored');
    const notificationsTitle = [...element.querySelectorAll('h3')].find(
      (title) => title.textContent?.trim() === 'Notifications',
    )!;
    expect(entry!.compareDocumentPosition(notificationsTitle)).toBe(
      Node.DOCUMENT_POSITION_FOLLOWING,
    );
  });

  it('leaves the closely monitored entry out for a non-admin', async () => {
    const { element } = await render([{ id: 'b', name: 'Bentonite' }], false);

    expect(
      element.querySelector('[data-testid="monitoring-menu-closely-monitored-entry"]'),
    ).toBeNull();
  });
});
