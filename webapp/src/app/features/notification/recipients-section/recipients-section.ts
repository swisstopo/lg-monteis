import { HttpErrorResponse, HttpStatusCode } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  linkedSignal,
  resource,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatChipsModule } from '@angular/material/chips';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatSelectChange, MatSelectModule } from '@angular/material/select';
import { DirectoryUserDto, RecipientControllerService } from '@core/generated';
import { toErrorDtos } from '@core/http/api-error.model';
import { skipGlobalErrorToast } from '@core/http/http-context';
import { ToastService } from '@core/notifications/toast.service';
import { userDirectoryErrorKey } from '@core/user-directory/user-directory-error';
import { UserNamePipe, UserOptionPipe } from '@core/user-directory/user-name';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

const USER_IDS_FIELD = 'userIds';

// unknown experiment, Keycloak denied, Keycloak down
const SECTION_ERROR_STATUSES = [
  HttpStatusCode.NotFound,
  HttpStatusCode.BadGateway,
  HttpStatusCode.ServiceUnavailable,
];

@Component({
  selector: 'app-recipients-section',
  imports: [
    MatButtonModule,
    MatChipsModule,
    MatFormFieldModule,
    MatIconModule,
    MatSelectModule,
    TranslatePipe,
    UserNamePipe,
    UserOptionPipe,
  ],
  templateUrl: './recipients-section.html',
  styleUrl: './recipients-section.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RecipientsSection {
  private readonly recipientApi = inject(RecipientControllerService);
  private readonly toastService = inject(ToastService);
  private readonly translateService = inject(TranslateService);

  readonly experimentId = input.required<string>();

  // the section shows these itself, the global toast the others
  protected readonly recipients = resource({
    params: () => this.experimentId(),
    loader: ({ params: experimentId }) =>
      firstValueFrom(
        this.recipientApi.findRecipientsOf(experimentId, 'body', false, {
          context: skipGlobalErrorToast(...SECTION_ERROR_STATUSES),
        }),
      ),
  });

  protected readonly errorKey = computed(() => {
    const error = this.recipients.error();
    return error instanceof HttpErrorResponse && SECTION_ERROR_STATUSES.includes(error.status)
      ? userDirectoryErrorKey(error)
      : undefined;
  });

  protected readonly selected = linkedSignal<DirectoryUserDto[]>(() =>
    this.recipients.hasValue()
      ? this.recipients
          .value()
          .candidates.filter((candidate) => candidate.selected)
          .map((candidate) => candidate.user)
      : [],
  );

  protected readonly offered = computed(() => {
    if (!this.recipients.hasValue()) return [];
    const selectedIds = new Set(this.selected().map((recipient) => recipient.id));
    return this.recipients
      .value()
      .candidates.map((candidate) => candidate.user)
      .filter((user) => !selectedIds.has(user.id));
  });

  protected readonly saving = signal(false);
  protected readonly saveError = signal<string | undefined>(undefined);

  protected add(event: MatSelectChange<DirectoryUserDto>): void {
    this.selected.update((selected) => [...selected, event.value]);
    // select only picks, the chips hold the list
    event.source.value = undefined;
  }

  protected remove(recipient: DirectoryUserDto): void {
    this.selected.update((selected) => selected.filter(({ id }) => id !== recipient.id));
  }

  protected async save(): Promise<void> {
    this.saving.set(true);
    this.saveError.set(undefined);
    try {
      const stored = await firstValueFrom(
        this.recipientApi.replaceRecipientsOf(this.experimentId(), {
          userIds: this.selected().map((recipient) => recipient.id),
        }),
      );
      this.recipients.set(stored);
      this.toastService.success(
        this.translateService.translate('notification.recipients.success')(),
      );
    } catch (error) {
      // restErrorInterceptor toasts GLOBAL errors only, edits stay for a retry
      this.saveError.set(toErrorDtos(error).find((e) => e.field === USER_IDS_FIELD)?.messageKey);
    } finally {
      this.saving.set(false);
    }
  }
}
