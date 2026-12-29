import { Box3, Vector3 } from 'three';
import { writeGlb } from './gltf-writer';
import { IfcElement } from './ifc-element';
import { OctreeNode } from './octree';

export interface TileFile {
  name: string;
  data: ArrayBuffer;
}

interface Tile {
  boundingVolume: { box: number[] };
  geometricError: number;
  refine: 'ADD';
  content?: { uri: string };
  children?: Tile[];
}

/**
 * Writes the `tileset.json` describing the octree, and one `.glb` per leaf. The viewer reads the
 * floor height from the `extras`, it is in the same axes as the position.
 */
export function writeTileset(
  root: OctreeNode<IfcElement>,
  position: Vector3,
  floorHeight?: number,
): TileFile[] {
  const tiles: TileFile[] = [];

  function writeTile({ bounds, elements, children }: OctreeNode<IfcElement>): Tile {
    const tile: Tile = {
      boundingVolume: { box: toZUpBox(bounds) },
      // leaves show full detail, the other nodes are empty and miss everything they contain
      geometricError: children.length === 0 ? 0 : bounds.getSize(new Vector3()).length(),
      refine: 'ADD',
    };
    if (children.length > 0) return { ...tile, children: children.map(writeTile) };

    const uri = `tile_${tiles.length}.glb`;
    tiles.push({ name: uri, data: writeGlb(elements) });
    return { ...tile, content: { uri } };
  }

  const rootTile = writeTile(root);
  const tileset = {
    asset: { version: '1.1', generator: 'monteis-tiling-web' },
    extras: { floorHeight },
    geometricError: rootTile.geometricError,
    root: {
      ...rootTile,
      transform: [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, ...position.toArray(), 1],
    },
  };
  const data = new TextEncoder().encode(JSON.stringify(tileset)).buffer;
  return [{ name: 'tileset.json', data }, ...tiles];
}

/** 3D Tiles is Z-up while glTF content is Y-up: x'=x, y'=-z, z'=y. */
export function toZUp({ x, y, z }: Vector3): Vector3 {
  return new Vector3(x, -z, y);
}

/** Center followed by the three half axes. */
function toZUpBox(bounds: Box3): number[] {
  const center = toZUp(bounds.getCenter(new Vector3()));
  const half = bounds.getSize(new Vector3()).multiplyScalar(0.5);
  return [...center.toArray(), half.x, 0, 0, 0, half.z, 0, 0, 0, half.y];
}
