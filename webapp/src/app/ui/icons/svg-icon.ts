import { Component, input } from '@angular/core';
import { MatIcon } from '@angular/material/icon';

/**
 * Renders an icon of `public/icons`. Only needed where a component is expected, e.g. in the custom
 * `appIconProvider`; a template can use `<mat-icon svgIcon="…">` directly.
 */
@Component({
  selector: 'app-svg-icon',
  imports: [MatIcon],
  template: '<mat-icon [svgIcon]="name()" />',
})
export class SvgIcon {
  readonly name = input.required<string>();
}
