import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  resource,
  signal,
} from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import { FulcrumDocumentResponseDto } from '@core/generated';
import { ToastService } from '@core/notifications/toast.service';
import { FulcrumSync } from '@features/fulcrum-document/fulcrum-sync/fulcrum-sync';
import { FulcrumDocumentService } from '@features/fulcrum-document/services/fulcrum-document.service';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { FileDownloadService } from '@ui/file-download/file-download.service';
import { InlineMessage } from '@ui/inline-message/inline-message';
import { TableHeader } from '@ui/table-header/table-header';
import Table from '@ui/table/table';
import { UrlFilter } from '@ui/table/url-filter';
import { GridOptions } from 'ag-grid-community';
import { createColumns } from './columns';
import { matchesSearch } from './search';

@Component({
  selector: 'app-fulcrum-document-table',
  imports: [
    TableHeader,
    TranslatePipe,
    Table,
    InlineMessage,
    FulcrumSync,
    MatButton,
    MatIcon,
    UrlFilter,
  ],
  templateUrl: './fulcrum-document-table.html',
  styleUrl: '../../../ui/table/table-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export default class FulcrumDocumentTable {
  private readonly documentService = inject(FulcrumDocumentService);
  private readonly fileDownloadService = inject(FileDownloadService);
  private readonly toastService = inject(ToastService);
  private readonly translateService = inject(TranslateService);
  private readonly view = inject(WorkbenchView);

  readonly searchTerm = signal<string>('');

  protected readonly selectedDocument = signal<FulcrumDocumentResponseDto | undefined>(undefined);

  // one request: the keywords filter offers the keywords of the loaded documents
  private readonly loadedDocuments = this.documentService.getDocuments();

  protected readonly columns = createColumns(() => this.loadedDocuments);

  protected readonly documents = resource({ loader: () => this.loadedDocuments });

  // undefined while loading, so the grid shows its loading overlay instead of "no rows"
  protected readonly visibleRows = computed(() => {
    if (!this.documents.hasValue()) return undefined;
    const term = this.searchTerm();
    return this.documents.value().filter((document) => matchesSearch(document, term));
  });

  protected readonly gridOptions: GridOptions<FulcrumDocumentResponseDto> = { domLayout: 'normal' };

  constructor() {
    effect(() => {
      this.view.title = this.translateService.translate('tab.fulcrumDocument')();
    });
  }

  onSearch(term: string): void {
    this.searchTerm.set(term);
  }

  onSelectionChanged(rows: FulcrumDocumentResponseDto[]): void {
    this.selectedDocument.set(rows[0]);
  }

  onView(): Promise<void> {
    const document = this.selectedDocument();
    if (!document) return Promise.resolve();
    return this.toastOnFailure(() =>
      this.fileDownloadService.openInNewTab(() => this.documentService.getContent(document.id)),
    );
  }

  onDownload(): Promise<void> {
    const document = this.selectedDocument();
    if (!document) return Promise.resolve();
    return this.toastOnFailure(async () =>
      this.fileDownloadService.download(
        await this.documentService.getContent(document.id),
        document.file.fileName,
      ),
    );
  }

  private async toastOnFailure(action: () => Promise<void>): Promise<void> {
    try {
      await action();
    } catch {
      this.toastService.error(
        this.translateService.translate('fulcrumDocument.file.error.download')(),
      );
    }
  }

  protected getRowId = (row: FulcrumDocumentResponseDto): string => row.id;
}
