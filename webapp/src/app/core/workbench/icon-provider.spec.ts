import { WorkbenchIconDescriptor } from '@scion/workbench';
import { MaterialIcon } from '@ui/icons/material-icon';
import { SvgIcon } from '@ui/icons/svg-icon';
import { appIconProvider } from './icon-provider';

describe('appIconProvider', () => {
  it('renders a Material icon', () => {
    const descriptor = appIconProvider('settings') as WorkbenchIconDescriptor;

    expect(descriptor.component).toBe(MaterialIcon);
    expect(descriptor.inputs).toEqual({ ligature: 'settings' });
  });

  it('resolves a custom application icon', () => {
    const descriptor = appIconProvider('app.admin') as WorkbenchIconDescriptor;

    expect(descriptor.component).toBe(SvgIcon);
    expect(descriptor.inputs).toEqual({ name: 'user--avatar' });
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
