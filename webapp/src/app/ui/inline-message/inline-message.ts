import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { MatIcon } from '@angular/material/icon';

export type InlineMessageSeverity = 'error' | 'warning';

const ICONS: Record<InlineMessageSeverity, string> = {
  error: 'error_outline',
  warning: 'warning',
};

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

  protected readonly icon = computed(() => ICONS[this.severity()]);
  protected readonly role = computed(() => ROLES[this.severity()]);
}
