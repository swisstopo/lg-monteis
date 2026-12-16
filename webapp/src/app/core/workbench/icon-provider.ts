import { WorkbenchIconProviderFn } from '@scion/workbench';
import { SvgIcon } from '@ui/icons/svg-icon';

/**
 * Icons of `public/icons` used in the workbench: our own, keyed with an `app.` prefix, and
 * replacements of workbench icons to follow the styleguide (MON-182), e.g. the minimize button in
 * the header of a docked part.
 */
const ICONS: Record<string, string> = {
  'app.measurements': 'text-link--analysis',
  'app.setup': 'software-resource--cluster',
  'app.knowledge': 'ibm-watson--knowledge-studio',
  'app.monitoring': 'cloud--monitoring',
  'app.admin': 'user--avatar',
  'workbench.minimize': 'side-panel--close',
};

/** Resolves the icons referenced in the workbench layout, leaves all others to the workbench. */
export const appIconProvider: WorkbenchIconProviderFn = (icon) =>
  icon in ICONS ? { component: SvgIcon, inputs: { name: ICONS[icon] } } : undefined;
