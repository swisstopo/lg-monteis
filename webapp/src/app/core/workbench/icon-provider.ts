import { WorkbenchIconProviderFn } from '@scion/workbench';
import { MaterialIcon } from '@ui/icons/material-icon';
import { SvgIcon } from '@ui/icons/svg-icon';

/**
 * Custom application icons of `public/icons`, keyed with an `app.` prefix to distinguish them from
 * Material ligatures.
 */
const APP_ICONS: Record<string, string> = {
  'app.measurements': 'text-link--analysis',
  'app.setup': 'software-resource--cluster',
  'app.knowledge': 'ibm-watson--knowledge-studio',
  'app.monitoring': 'cloud--monitoring',
  'app.admin': 'user--avatar',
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
    return { component: SvgIcon, inputs: { name: APP_ICONS[icon] } };
  }
  return { component: MaterialIcon, inputs: { ligature: icon } };
};
