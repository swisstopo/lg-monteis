import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { MatIcon } from '@angular/material/icon';

export type InlineMessageSeverity = 'error' | 'warning';

const ROLES: Record<InlineMessageSeverity, 'alert' | 'status'> = {
  error: 'alert',
  warning: 'status',
};

@Component({
  imports: [MatIcon],
  selector: 'app-inline-message',
  styleUrl: './inline-message.scss',
  templateUrl: './inline-message.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class]': 'severity()' },
})
export class InlineMessage {
  readonly message = input.required<string>();
  readonly severity = input<InlineMessageSeverity>('error');

  protected readonly role = computed(() => ROLES[this.severity()]);
}
