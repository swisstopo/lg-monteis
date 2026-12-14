import { Routes } from '@angular/router';
import { ADMIN, authorizationGuard } from '@core/auth/authorization.guard';

export const ADMIN_ROUTES: Routes = [
  {
    path: 'organisation-table',
    canActivate: [authorizationGuard(ADMIN)],
    loadComponent: () => import('./organisatoin/organisation-table/organisation-table'),
  },
  {
    path: 'resources',
    canActivate: [authorizationGuard(ADMIN)],
    loadComponent: () => import('./resources-3dmodel/resources-3dmodel'),
  },
];
