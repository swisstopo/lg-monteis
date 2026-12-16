import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { FieldTree } from '@angular/forms/signals';

/**
 * The messages of a signal-form field, as the content of its mat-error. On the mat-error itself,
 * the form field only projects a direct mat-error child, and only while the control is in error.
 */
@Component({
  selector: 'mat-error[appFieldErrors]',
  template: '{{ messages() }}',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FieldErrors {
  readonly field = input.required<FieldTree<unknown>>({ alias: 'appFieldErrors' });

  protected readonly messages = computed(() =>
    this.field()()
      .errors()
      .map((error) => error.message)
      .filter(Boolean)
      .join(' '),
  );
}
