import { inject } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { PermissionsService } from '@core/auth/permissions.service';
import { translate } from '@ngx-translate/core';
import { MAIN_AREA, provideWorkbench, WorkbenchLayoutFactory } from '@scion/workbench';
import { SVG_ICONS } from '@ui/icons/provide-svg-icons';
import { addMonitoringMenu } from '@ui/menus/monitoring-menu/add-monitoring-menu';
import { firstValueFrom, map } from 'rxjs';

const commonLayout = (factory: WorkbenchLayoutFactory) =>
  factory
    .addPart(MAIN_AREA)
    .navigatePart(MAIN_AREA, ['measurements-overview'])
    .addPart(
      'measurements-menu',
      { dockTo: 'left-top' },
      { label: '%menu.measurements', icon: 'text-link--analysis' },
    )
    .navigatePart('measurements-menu', ['measurements-menu'])
    .activatePart('measurements-menu')
    .addPart(
      'setup-menu',
      { dockTo: 'left-top' },
      { label: '%menu.setup', icon: 'software-resource--cluster' },
    )
    .navigatePart('setup-menu', ['setup-menu'])
    .activatePart('setup-menu')
    .addPart(
      'knowledge-menu',
      { dockTo: 'left-top' },
      { label: '%menu.knowledge', icon: 'ibm-watson--knowledge-studio' },
    )
    .navigatePart('knowledge-menu', ['knowledge-menu']);

const baseLayout = (factory: WorkbenchLayoutFactory) => addMonitoringMenu(commonLayout(factory));

const adminLayout = async (factory: WorkbenchLayoutFactory) =>
  (await baseLayout(factory))
    .addPart('admin-menu', { dockTo: 'left-top' }, { label: '%menu.admin', icon: 'user--avatar' })
    .navigatePart('admin-menu', ['admin-menu']);

const isAdmin = () =>
  firstValueFrom(
    inject(PermissionsService).currentUser$.pipe(map((user) => user.canWriteAllExperiments)),
  );

export const workbenchConfig = provideWorkbench({
  // Delegates SCION Workbench's `%key` translation syntax to ngx-translate, so part labels use
  // the same translation keys and service as the rest of the application.
  textProvider: (key, params) => translate(key, params),
  // Resolves the icons of public/icons, leaves all others to the workbench.
  iconProvider: (icon) => {
    // the workbench dictates this name
    const svgIcon = icon === 'workbench.minimize' ? 'side-panel--close' : icon;
    return SVG_ICONS.includes(svgIcon) ? { component: MatIcon, inputs: { svgIcon } } : undefined;
  },
  // one perspective per role with opposite checks, so only one gets registered. scion stores the
  // layout per perspective and never restores an unregistered one, an admin layout can't leak to a
  // non-admin on the same browser. `default` is the id scion uses for a plain layout, keeps the
  // layouts stored before MON-199 working
  layout: {
    perspectives: [
      { id: 'default', layout: baseLayout, canActivate: async () => !(await isAdmin()) },
      { id: 'admin', layout: adminLayout, canActivate: isAdmin },
    ],
  },
});
