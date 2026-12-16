import { inject, provideAppInitializer } from '@angular/core';
import { MatIconRegistry } from '@angular/material/icon';
import { DomSanitizer } from '@angular/platform-browser';

/**
 * Lets `<mat-icon svgIcon="name">` load `public/icons/name.svg`. The icons are from the IBM Carbon
 * Design System (Apache-2.0), under their original names:
 * https://github.com/carbon-design-system/carbon/tree/main/packages/icons/src/svg/32
 */
export function provideSvgIcons() {
  return provideAppInitializer(() => {
    const sanitizer = inject(DomSanitizer);
    inject(MatIconRegistry).addSvgIconResolver((name) =>
      sanitizer.bypassSecurityTrustResourceUrl(`/icons/${name}.svg`),
    );
  });
}
