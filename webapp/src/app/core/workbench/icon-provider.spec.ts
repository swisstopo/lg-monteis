import { WorkbenchIconDescriptor } from '@scion/workbench';
import { SvgIcon } from '@ui/icons/svg-icon';
import { appIconProvider } from './icon-provider';

describe('appIconProvider', () => {
  it('resolves a custom application icon', () => {
    const descriptor = appIconProvider('app.admin') as WorkbenchIconDescriptor;

    expect(descriptor.component).toBe(SvgIcon);
    expect(descriptor.inputs).toEqual({ name: 'user--avatar' });
  });

  it('replaces the minimize icon of a docked part with the styleguide icon', () => {
    const descriptor = appIconProvider('workbench.minimize') as WorkbenchIconDescriptor;

    expect(descriptor.component).toBe(SvgIcon);
    expect(descriptor.inputs).toEqual({ name: 'side-panel--close' });
  });

  it('leaves icons of the workbench itself to the workbench', () => {
    expect(appIconProvider('workbench.close')).toBeUndefined();
  });
});
