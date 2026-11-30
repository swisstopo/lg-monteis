import { writeGlb } from './gltf-writer';
import { IfcElement } from './ifc-element';
import { OctreeNode } from './octree';

export interface Tile {
  transform: number[] | undefined;
  children: Tile[];
  boundingVolume: unknown;
  content: object | undefined;
  geometricError: number;
  refine: string;
}

export interface Tileset {
  root: Tile;
  asset: object;
  geometricError: number;
}

export interface TilesetResult {
  tilesetJson: Tileset;
  /** Filename (e.g. "tile_0.glb") -> GLB bytes. */
  tiles: Map<string, Uint8Array>;
}

function buildTileJson(
  node: OctreeNode,
  elements: IfcElement[],
  tiles: Map<string, Uint8Array>,
  tileCounter: { next: number },
): Tile {
  const isLeaf = node.children.length === 0;
  const tile: Tile = {
    boundingVolume: node.bounds.boundingVolume,
    // Leaves are already full detail, so there's no error incurred by not refining further.
    // Internal nodes report their own extent, so the client only descends into children once
    // this tile would be too coarse to be worth the screen space it occupies.
    geometricError: isLeaf ? 0 : node.bounds.diagonalLength,
    refine: 'ADD',
    content: undefined,
    children: [],
    transform: undefined,
  };

  if (node.elementIndices.length > 0) {
    const filename = `tile_${tileCounter.next++}.glb`;
    tiles.set(filename, writeGlb(elements, node.elementIndices));
    tile['content'] = { uri: filename };
  }

  if (node.children.length > 0) {
    tile['children'] = node.children.map((child) =>
      buildTileJson(child, elements, tiles, tileCounter),
    );
  }

  return tile;
}

/** Writes the 3D Tiles `tileset.json` describing the octree, plus one `.glb` per leaf that
 * actually holds geometry. Mirrors tiling/src/export/TilesetWriter.{h,cpp}. */
export function buildTileset(
  root: OctreeNode,
  elements: IfcElement[],
  globalOffset: [number, number, number],
): TilesetResult {
  const tiles = new Map<string, Uint8Array>();
  const rootTile = buildTileJson(root, elements, tiles, { next: 0 });
  rootTile['transform'] = [
    1.0,
    0.0,
    0.0,
    0.0,
    0.0,
    1.0,
    0.0,
    0.0,
    0.0,
    0.0,
    1.0,
    0.0,
    globalOffset[0],
    globalOffset[1],
    globalOffset[2],
    1.0,
  ];

  const tilesetJson = {
    asset: { version: '1.0', generator: 'monteis-tiling-web' },
    geometricError: rootTile['geometricError'],
    root: rootTile,
  };

  return { tilesetJson, tiles };
}
