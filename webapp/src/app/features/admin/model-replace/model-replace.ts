import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, effect, inject, OnDestroy, signal } from '@angular/core';
import { form, FormField, FormRoot, required } from '@angular/forms/signals';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatError } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinner } from '@angular/material/progress-spinner';
import { ToastService } from '@core/notifications/toast.service';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { SidePanelLayout } from '@ui/side-panel-layout/side-panel-layout';
import { firstValueFrom } from 'rxjs';
import { Vector3 } from 'three';

import { TilingConfig } from '@features/visualization/tiling/ifc-tiler';
import {
  TilingWorkerRequest,
  TilingWorkerResponse,
} from '@features/visualization/tiling/tiling.worker';

const TILE_UPLOAD_URL = '/api/tiles';

// Matches the defaults the native monteis-tiling binary uses (see /tiling/README.md), so tilesets
// produced client-side and server-side are comparably sized.
const TILING_CONFIG: TilingConfig = {
  maxElementsPerTile: 50,
  maxDepth: 8,
  worldPosition: new Vector3(2579370, 1247646, 520),
};

@Component({
  selector: 'app-model-replace',
  imports: [
    FormField,
    FormRoot,
    MatButtonModule,
    MatCheckboxModule,
    MatError,
    MatIconModule,
    MatProgressSpinner,
    SidePanelLayout,
    TranslatePipe,
  ],
  templateUrl: './model-replace.html',
  styleUrl: './model-replace.scss',
})
export default class ModelReplace implements OnDestroy {
  private readonly http = inject(HttpClient);
  private readonly translateService = inject(TranslateService);
  private readonly toastService = inject(ToastService);

  protected readonly uploadModel = signal<{
    ifcFile: File | null;
    consent: boolean;
  }>({ ifcFile: null, consent: false });
  readonly uploadForm = form(
    this.uploadModel,
    (model) => {
      required(model.ifcFile);
      required(model.consent);
    },
    {
      submission: {
        action: async () => {
          const { ifcFile } = this.uploadModel();
          await this.onSubmit(ifcFile!); // must return a Promise
        },
      },
    },
  );

  protected readonly dragging = signal(false);
  protected readonly busy = signal(false);
  protected readonly statusMessage = signal<string | null>(null);
  protected readonly errorMessage = signal<string | null>(null);

  private tilingWorker?: Worker;

  constructor(view: WorkbenchView) {
    effect(() => {
      view.title = this.translateService.translate('tab.modelReplace')();
    });
  }

  ngOnDestroy(): void {
    this.tilingWorker?.terminate();
  }

  protected selectFile(fileInput: HTMLInputElement): void {
    const ifcFile = fileInput.files?.[0] ?? null;
    fileInput.value = '';
    this.setIfcFile(ifcFile);
  }

  protected dropFile(event: DragEvent): void {
    // the browser would open the file otherwise
    event.preventDefault();
    this.dragging.set(false);
    this.setIfcFile(event.dataTransfer?.files[0] ?? null);
  }

  /** The `accept` of the file input holds neither for a drop nor for "all files" in the dialog. */
  private setIfcFile(file: File | null): void {
    if (!file) return;
    const isIfc = file.name.toLowerCase().endsWith('.ifc');
    this.errorMessage.set(
      isIfc ? null : this.translateService.translate('modelReplace.error.fileType')(),
    );
    if (isIfc) this.setFile(file);
  }

  protected setFile(ifcFile: File | null): void {
    this.uploadModel.update((model) => ({ ...model, ifcFile }));
  }

  /**
   * Reads the selected IFC file, tiles it in a Web Worker (parsing, triangulation and octree
   * partitioning all happen off the main thread via web-ifc/WASM - see ../../visualization/tiling/tiling.worker.ts),
   * uploads the resulting tileset to the backend, then reloads the viewer against it.
   */
  protected async onSubmit(ifcFile: File): Promise<void> {
    this.errorMessage.set(null);
    this.busy.set(true);
    this.statusMessage.set(this.translateService.translate('modelReplace.status.reading')());

    try {
      await this.runTilingWorker(await ifcFile.arrayBuffer());
    } catch (error) {
      console.error('Replacing the 3D model failed', error);
      this.errorMessage.set(
        this.translateService.translate(
          error instanceof HttpErrorResponse
            ? 'modelReplace.error.upload'
            : 'modelReplace.error.tiling',
        )(),
      );
    } finally {
      this.statusMessage.set(null);
      this.busy.set(false);
    }
  }

  private async runTilingWorker(ifcBytes: ArrayBuffer): Promise<void> {
    return new Promise((resolve, reject) => {
      const worker = new Worker(
        new URL('../../visualization/tiling/tiling.worker', import.meta.url),
        {
          type: 'module',
        },
      );
      this.tilingWorker = worker;

      worker.onmessage = ({ data }: MessageEvent<TilingWorkerResponse>) => {
        switch (data.type) {
          case 'progress':
            this.statusMessage.set(
              this.translateService.translate(`modelReplace.status.${data.phase}`)(),
            );
            break;
          case 'done':
            this.statusMessage.set(
              this.translateService.translate('modelReplace.status.uploading')(),
            );
            this.uploadTiles(data.files, data.skippedCount)
              .finally(() => this.disposeTilingWorker())
              .then(resolve)
              .catch(reject);
            break;
          case 'error':
            this.disposeTilingWorker();
            reject(new Error(data.message));
            break;
        }
      };
      worker.onerror = (event: ErrorEvent) => {
        this.disposeTilingWorker();
        reject(new Error(event.message || 'Tiling worker crashed'));
      };

      const request: TilingWorkerRequest = { ifcBytes, config: TILING_CONFIG };
      worker.postMessage(request, [ifcBytes]);
    });
  }

  private disposeTilingWorker(): void {
    this.tilingWorker?.terminate();
    this.tilingWorker = undefined;
  }

  private async uploadTiles(
    files: { name: string; data: ArrayBuffer }[],
    skippedCount: number,
  ): Promise<void> {
    const formData = new FormData();
    for (const file of files) {
      formData.append('files', new Blob([file.data]), file.name);
    }

    await firstValueFrom(this.http.post(TILE_UPLOAD_URL, formData));
    // TODO reload 3d scene?
    this.toastService.success(
      skippedCount > 0
        ? this.translateService.translate('modelReplace.status.done-with-skipped', {
            skippedCount: `${skippedCount}`,
          })()
        : this.translateService.translate('modelReplace.status.done')(),
    );
  }
}
