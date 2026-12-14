import { HttpClient } from '@angular/common/http';
import { Component, effect, inject, OnDestroy, signal } from '@angular/core';
import { form, FormField, FormRoot, required } from '@angular/forms/signals';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatChipsModule } from '@angular/material/chips';
import { MatError } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinner } from '@angular/material/progress-spinner';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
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
  selector: 'app-resources-3dmodelsensor-table',
  imports: [
    FormField,
    FormRoot,
    MatButtonModule,
    MatCheckboxModule,
    MatChipsModule,
    MatError,
    MatIconModule,
    MatProgressSpinner,
    TranslatePipe,
  ],
  templateUrl: './resources-3dmodel.html',
  styleUrl: './resources-3dmodel.scss',
})
export default class Resources3dModel implements OnDestroy {
  private readonly http = inject(HttpClient);
  private readonly translateService = inject(TranslateService);

  protected readonly uploadModel = signal<{
    ifcFile: File | null;
    consent: boolean;
  }>({ ifcFile: null, consent: false });
  readonly uploadForm = form(
    this.uploadModel,
    (model) => {
      required(model.ifcFile);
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

  protected readonly busy = signal(false);
  protected readonly statusMessage = signal<string | null>(null);
  protected readonly errorMessage = signal<string | null>(null);

  private tilingWorker?: Worker;

  constructor(view: WorkbenchView) {
    effect(() => {
      view.title = this.translateService.translate('tab.resources-3dmodel')();
    });
  }

  ngOnDestroy(): void {
    this.tilingWorker?.terminate();
  }

  protected selectFile(fileInput: HTMLInputElement): void {
    const ifcFile = fileInput.files?.[0] ?? null;
    fileInput.value = '';
    this.uploadModel.update((model) => ({ ...model, ifcFile }));
  }

  removeFile() {
    this.uploadModel.update((model) => ({ ...model, ifcFile: null }));
  }

  get selectedFile(): File | null {
    return this.uploadModel().ifcFile;
  }

  /**
   * Reads the selected IFC file, tiles it in a Web Worker (parsing, triangulation and octree
   * partitioning all happen off the main thread via web-ifc/WASM - see ../../visualization/tiling/tiling.worker.ts),
   * uploads the resulting tileset to the backend, then reloads the viewer against it.
   */
  protected async onSubmit(ifcFile: File): Promise<void> {
    this.errorMessage.set(null);
    this.busy.set(true);
    this.statusMessage.set(this.translateService.translate('resources-3dmodel.status.reading')());

    return ifcFile
      .arrayBuffer()
      .then((buffer) => this.runTilingWorker(buffer))
      .catch((error) => this.fail(error.message))
      .then(() => this.statusMessage.set(null));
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
              this.translateService.translate(`resources-3dmodel.status.${data.phase}`)(),
            );
            break;
          case 'done':
            this.statusMessage.set(
              this.translateService.translate('resources-3dmodel.status.uploading')(),
            );
            this.uploadTiles(data.files, data.skippedCount)
              .finally(() => this.disposeTilingWorker())
              .then(resolve)
              .catch(reject);
            break;
          case 'error':
            this.fail(data.message);
            this.disposeTilingWorker();
            reject();
            break;
        }
      };
      worker.onerror = (event: ErrorEvent) => {
        this.fail(event.message || 'Tiling worker crashed');
        this.disposeTilingWorker();
        reject();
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

    try {
      await firstValueFrom(this.http.post(TILE_UPLOAD_URL, formData));
      // TODO reload 3d scene?
      this.statusMessage.set(
        skippedCount > 0
          ? this.translateService.translate('resources-3dmodel.status.done-with-skipped', {
              skippedCount: `${skippedCount}`,
            })()
          : this.translateService.translate('resources-3dmodel.status.done')(),
      );
    } finally {
      this.busy.set(false);
    }
  }

  private fail(error: unknown): void {
    this.errorMessage.set(error instanceof Error ? error.message : String(error));
    this.busy.set(false);
  }
}
