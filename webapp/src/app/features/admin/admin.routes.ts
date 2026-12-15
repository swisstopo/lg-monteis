import { Routes } from '@angular/router';
import { ADMIN, authorizationGuard } from '@core/auth/authorization.guard';

export const ADMIN_ROUTES: Routes = [
  {
    path: 'organisation-table',
    canActivate: [authorizationGuard(ADMIN)],
    loadComponent: () => import('./organisatoin/organisation-table/organisation-table'),
  },
  {
    path: '3d-model-replace',
    canActivate: [authorizationGuard(ADMIN)],
    loadComponent: () => import('./model-replace/model-replace'),
  },
];
