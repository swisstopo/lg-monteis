import { Routes } from '@angular/router';

export const RESOURCES_ROUTES: Routes = [
  {
    path: 'resources',
    loadComponent: () => import('./resources-3dmodel/resources-3dmodel'),
  },
];
