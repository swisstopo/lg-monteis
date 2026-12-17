import { inject, provideAppInitializer } from '@angular/core';
import { MatIconRegistry } from '@angular/material/icon';
import { DomSanitizer } from '@angular/platform-browser';

/**
 * The icons of `public/icons`, from the IBM Carbon Design System (Apache-2.0) under their original
 * names: https://github.com/carbon-design-system/carbon/tree/main/packages/icons/src/svg/32
 */
export const SVG_ICONS = [
  'add',
  'checkmark--filled',
  'close',
  'close--outline',
  'cloud--monitoring',
  'cloud--offline',
  'copy',
  'download',
  'edit',
  'ibm-watson--knowledge-studio',
  'image--reference',
  'launch',
  'locked',
  'logout',
  'overflow-menu--vertical',
  'renew',
  'save',
  'search',
  'side-panel--close',
  'software-resource--cluster',
  'text-link--analysis',
  'trash-can',
  'upload',
  'user--avatar',
  'view',
  'warning',
  'warning--filled',
  'zoom--area',
  'zoom--in',
  'zoom--out',
  'zoom--reset',
];

/** Lets `<mat-icon svgIcon="name">` load `public/icons/name.svg`. */
export function provideSvgIcons() {
  return provideAppInitializer(() => {
    const registry = inject(MatIconRegistry);
    const sanitizer = inject(DomSanitizer);
    // mat-icon inserts the files unsanitized, so only trust this fixed list, never a dynamic name
    for (const name of SVG_ICONS) {
      registry.addSvgIcon(name, sanitizer.bypassSecurityTrustResourceUrl(`/icons/${name}.svg`));
    }
  });
}
