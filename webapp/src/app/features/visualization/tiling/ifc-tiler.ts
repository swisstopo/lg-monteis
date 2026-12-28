import { Vector3, Vector3Like } from 'three';
import { IfcAPI } from 'web-ifc';
import { extractElements } from './ifc-extractor';
import { buildOctree, OctreeConfig } from './octree';
import { TileFile, toZUp, writeTileset } from './tileset-writer';

export type TilingProgressPhase = 'parsing' | 'triangulating' | 'partitioning' | 'writing';

export interface TilingConfig extends OctreeConfig {
  /** Where to place a model with local coordinates (LV95). Ignored if it already is in LV95. */
  worldPosition?: Vector3Like;
}

export interface TilingResult {
  /** `tileset.json` and its `tile_N.glb` files. */
  files: TileFile[];
  /** Number of elements that are missing in the tileset, as they could not be triangulated. */
  skippedCount: number;
}

/** Converts an IFC file to a 3D Tiles tileset, see `tiling.worker.ts` and `cli/tiler.ts`. */
export async function tileIfcFile(
  ifcBytes: Uint8Array,
  config: TilingConfig,
  onProgress?: (phase: TilingProgressPhase) => void,
  wasmPath = '/wasm/',
): Promise<TilingResult> {
  const api = new IfcAPI();
  api.SetWasmPath(wasmPath, true);
  // only the single-threaded wasm binary is deployed
  await api.Init(undefined, true);

  onProgress?.('parsing');
  const modelID = api.OpenModel(ifcBytes);
  if (modelID < 0) throw new Error('Failed to parse IFC file');

  try {
    onProgress?.('triangulating');
    const { elements, origin, skippedExpressIds } = extractElements(api, modelID);
    if (elements.length === 0) throw new Error('No triangulated elements found in IFC file');
    if (skippedExpressIds.length > 0) {
      console.warn('IFC elements without triangulated geometry:', skippedExpressIds);
    }

    onProgress?.('partitioning');
    const root = buildOctree(elements, config);

    onProgress?.('writing');
    const position = toZUp(origin);
    if (config.worldPosition && !isLv95(position)) position.add(config.worldPosition);
    return { files: writeTileset(root, position), skippedCount: skippedExpressIds.length };
  } finally {
    api.CloseModel(modelID);
  }
}

/** Whether the position is within (roughly) Switzerland in LV95, far from any local coordinate. */
function isLv95({ x, y }: Vector3): boolean {
  return x > 2_400_000 && x < 2_900_000 && y > 1_000_000 && y < 1_400_000;
}
