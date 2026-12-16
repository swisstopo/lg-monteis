import { ComponentType } from '@angular/cdk/portal';
import { WorkbenchIconProviderFn } from '@scion/workbench';
import { AdminIcon } from '@ui/icons/admin-icon';
import { KnowledgeIcon } from '@ui/icons/knowledge-icon';
import { MaterialIcon } from '@ui/icons/material-icon';
import { MeasurementsIcon } from '@ui/icons/measurements-icon';
import { MonitoringIcon } from '@ui/icons/monitoring-icon';
import { SetupIcon } from '@ui/icons/setup-icon';

/**
 * Custom application icons, keyed with an `app.` prefix to distinguish them from Material ligatures.
 */
const APP_ICONS: Record<string, ComponentType<unknown>> = {
  'app.measurements': MeasurementsIcon,
  'app.setup': SetupIcon,
  'app.knowledge': KnowledgeIcon,
  'app.monitoring': MonitoringIcon,
  'app.admin': AdminIcon,
};

/**
 * Workbench icons replaced by a Material ligature to follow the styleguide (MON-182), e.g. the
 * minimize button in the header of a docked part.
 */
const WORKBENCH_ICON_OVERRIDES: Record<string, string> = {
  'workbench.minimize': 'left_panel_close',
};

/**
 * Resolves the icons referenced in the workbench layout, including the custom
 * APP_ICONS.
 */
export const appIconProvider: WorkbenchIconProviderFn = (icon) => {
  if (icon in WORKBENCH_ICON_OVERRIDES) {
    return { component: MaterialIcon, inputs: { ligature: WORKBENCH_ICON_OVERRIDES[icon] } };
  }
  if (icon.startsWith('workbench.')) {
    return undefined;
  }
  if (icon in APP_ICONS) {
    return APP_ICONS[icon];
  }
  return { component: MaterialIcon, inputs: { ligature: icon } };
};
