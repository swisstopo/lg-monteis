import { WorkbenchIconDescriptor } from '@scion/workbench';
import { AdminIcon } from '@ui/icons/admin-icon';
import { KnowledgeIcon } from '@ui/icons/knowledge-icon';
import { MaterialIcon } from '@ui/icons/material-icon';
import { MeasurementsIcon } from '@ui/icons/measurements-icon';
import { MonitoringIcon } from '@ui/icons/monitoring-icon';
import { SetupIcon } from '@ui/icons/setup-icon';
import { appIconProvider } from './icon-provider';

describe('appIconProvider', () => {
  it('renders a Material icon', () => {
    const descriptor = appIconProvider('settings') as WorkbenchIconDescriptor;

    expect(descriptor.component).toBe(MaterialIcon);
    expect(descriptor.inputs).toEqual({ ligature: 'settings' });
  });

  it.each([
    ['app.measurements', MeasurementsIcon],
    ['app.setup', SetupIcon],
    ['app.knowledge', KnowledgeIcon],
    ['app.monitoring', MonitoringIcon],
    ['app.admin', AdminIcon],
  ])('resolves the custom application icon %s', (key, component) => {
    expect(appIconProvider(key)).toBe(component);
  });

  it('replaces the minimize icon of a docked part with the styleguide icon', () => {
    const descriptor = appIconProvider('workbench.minimize') as WorkbenchIconDescriptor;

    expect(descriptor.component).toBe(MaterialIcon);
    expect(descriptor.inputs).toEqual({ ligature: 'left_panel_close' });
  });

  it('leaves icons of the workbench itself to the workbench', () => {
    expect(appIconProvider('workbench.close')).toBeUndefined();
  });
});
