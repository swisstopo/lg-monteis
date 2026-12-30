import { Vector3, Vector3Like } from 'three';
import { IfcAPI } from 'web-ifc';
import { IfcElement } from './ifc-element';
import { extractElements, ExtractionResult } from './ifc-extractor';
import { buildOctreePerSize, OctreeConfig } from './octree';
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
  const { elements, origin, skippedExpressIds } = await readElements(
    ifcBytes,
    onProgress,
    wasmPath,
  );
  if (elements.length === 0) throw new Error('No triangulated elements found in IFC file');
  if (skippedExpressIds.length > 0) {
    console.warn('IFC elements without triangulated geometry:', skippedExpressIds);
  }

  onProgress?.('partitioning');
  const root = buildOctreePerSize(elements, config);

  onProgress?.('writing');
  const position = toZUp(origin);
  if (config.worldPosition && !isLv95(position)) position.add(config.worldPosition);
  const floor = floorOf(elements);
  const floorHeight = floor === undefined ? undefined : position.z + floor;
  return {
    files: writeTileset(root, position, floorHeight),
    skippedCount: skippedExpressIds.length,
  };
}

/**
 * The typical height of the gallery floors, relative to the model's origin. The lab model has its
 * galleries and niches as `IfcVirtualElement`s, and nothing else. Other models have no floor.
 */
function floorOf(elements: IfcElement[]): number | undefined {
  const floors = elements
    .filter(({ ifcType }) => ifcType === 'IfcVirtualElement')
    .map(({ bounds }) => bounds.min.y)
    .sort((a, b) => a - b);
  return floors.at(floors.length / 2);
}

/**
 * On its own, so that nothing refers to web-ifc anymore while the tiles are written. Its memory
 * (hundreds of MB) never shrinks, not even after `CloseModel`: only the garbage collector can
 * release it, as a whole.
 */
async function readElements(
  ifcBytes: Uint8Array,
  onProgress: ((phase: TilingProgressPhase) => void) | undefined,
  wasmPath: string,
): Promise<ExtractionResult> {
  const api = new IfcAPI();
  api.SetWasmPath(wasmPath, true);
  // only the single-threaded wasm binary is deployed
  await api.Init(undefined, true);

  try {
    onProgress?.('parsing');
    const modelID = api.OpenModel(ifcBytes);
    if (modelID < 0) throw new Error('Failed to parse IFC file');

    onProgress?.('triangulating');
    return extractElements(api, modelID);
  } finally {
    api.Dispose();
  }
}

/** Whether the position is within (roughly) Switzerland in LV95, far from any local coordinate. */
function isLv95({ x, y }: Vector3): boolean {
  return x > 2_400_000 && x < 2_900_000 && y > 1_000_000 && y < 1_400_000;
}
