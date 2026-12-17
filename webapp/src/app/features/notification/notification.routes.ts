import { Routes } from '@angular/router';
import { ADMIN, authorizationGuard, writeExperiment } from '@core/auth/authorization.guard';

export const NOTIFICATION_ROUTES: Routes = [
  {
    path: 'monitoring/closely-monitored',
    canActivate: [authorizationGuard(ADMIN)],
    loadComponent: () => import('./closely-monitored-page/closely-monitored-page'),
  },
  {
    path: 'monitoring/:experimentId',
    canActivate: [authorizationGuard(writeExperiment('experimentId'))],
    loadComponent: () => import('./notification-page/notification-page'),
  },
];
