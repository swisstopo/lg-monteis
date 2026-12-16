import { Routes } from '@angular/router';
import { ADMIN, authorizationGuard } from '@core/auth/authorization.guard';

export const MENU_ROUTES: Routes = [
  {
    path: 'measurements-menu',
    loadComponent: () => import('./measurements-menu/measurements-menu'),
  },
  {
    path: 'setup-menu',
    loadComponent: () => import('./setup-menu/setup-menu'),
  },
  {
    path: 'knowledge-menu',
    loadComponent: () => import('./knowledge-menu/knowledge-menu'),
  },
  {
    path: 'monitoring-menu',
    loadComponent: () => import('./monitoring-menu/monitoring-menu'),
  },
  {
    path: 'admin-menu',
    canActivate: [authorizationGuard(ADMIN)],
    loadComponent: () => import('./admin-menu/admin-menu'),
  },
];
