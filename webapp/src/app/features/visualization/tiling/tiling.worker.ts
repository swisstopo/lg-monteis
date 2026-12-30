import { tileIfcFile, TilingConfig, TilingProgressPhase, TilingResult } from './ifc-tiler';

export interface TilingWorkerRequest {
  ifcBytes: ArrayBuffer;
  config: TilingConfig;
}

export type TilingWorkerResponse =
  | { type: 'progress'; phase: TilingProgressPhase }
  | ({ type: 'done' } & TilingResult)
  | { type: 'error'; message: string };

// Typed through the `Worker` interface (the shape seen from the main thread) rather than the
// "webworker" lib's `DedicatedWorkerGlobalScope`, since both expose the same postMessage/
// addEventListener surface and this lets the file type-check under the app's normal "dom" lib
// without a second, worker-only tsconfig.
const workerScope = self as unknown as Worker;

workerScope.addEventListener('message', (event: MessageEvent<TilingWorkerRequest>) => {
  void handleMessage(event.data);
});

async function handleMessage(request: TilingWorkerRequest): Promise<void> {
  try {
    const result = await tileIfcFile(new Uint8Array(request.ifcBytes), request.config, (phase) => {
      workerScope.postMessage({ type: 'progress', phase } satisfies TilingWorkerResponse);
    });

    workerScope.postMessage(
      { type: 'done', ...result } satisfies TilingWorkerResponse,
      result.files.map((file) => file.data),
    );
  } catch (error) {
    workerScope.postMessage({
      type: 'error',
      message: error instanceof Error ? error.message : String(error),
    } satisfies TilingWorkerResponse);
  }
}
