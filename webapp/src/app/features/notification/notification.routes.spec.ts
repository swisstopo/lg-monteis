import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Route, Router } from '@angular/router';
import { PermissionsService } from '@core/auth/permissions.service';
import { CurrentUserDto } from '@core/generated';
import { of } from 'rxjs';
import { describe, expect, it } from 'vitest';
import { NOTIFICATION_ROUTES } from './notification.routes';

const READER: CurrentUserDto = {
  isAdmin: false,
  canWriteAllExperiments: false,
  writeExperimentIds: [],
  canAccessDocuments: false,
};

@Component({ template: '' })
class PageStub {}

// real paths and guards; lazy pages swapped: loading them can outlast the test timeout in a full run
const ROUTES: Route[] = NOTIFICATION_ROUTES.map(({ loadComponent: _, ...route }) => ({
  ...route,
  component: PageStub,
}));

async function navigateAs(user: Partial<CurrentUserDto>, url: string) {
  TestBed.configureTestingModule({
    providers: [
      provideRouter(ROUTES),
      { provide: PermissionsService, useValue: { currentUser$: of({ ...READER, ...user }) } },
    ],
  });
  const router = TestBed.inject(Router);
  const navigated = await router.navigateByUrl(url);
  return { navigated, url: router.url };
}

describe('NOTIFICATION_ROUTES', () => {
  it('opens the closely monitored page for an admin', async () => {
    const { navigated, url } = await navigateAs({ isAdmin: true }, '/monitoring/closely-monitored');

    expect(navigated).toBe(true);
    expect(url).toBe('/monitoring/closely-monitored');
  });

  // experiment id 'closely-monitored' would let :experimentId match first
  it('denies the closely monitored page to a pi, before the experiment route can match it', async () => {
    const { navigated } = await navigateAs(
      { writeExperimentIds: ['closely-monitored'] },
      '/monitoring/closely-monitored',
    );

    expect(navigated).toBe(false);
  });

  it('still opens the notifications of an experiment the pi may write', async () => {
    const { navigated } = await navigateAs({ writeExperimentIds: ['x'] }, '/monitoring/x');

    expect(navigated).toBe(true);
  });
});
