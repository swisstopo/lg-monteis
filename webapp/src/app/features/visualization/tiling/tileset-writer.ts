import { Box3, Vector3 } from 'three';
import { writeGlb } from './gltf-writer';
import { IfcElement } from './ifc-element';
import { OctreeNode, sizeOf } from './octree';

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
  const files: TileFile[] = [];

  // The largest elements get the size of the site as the error, so that the viewer always shows
  // them. It would show nothing at all if they are tiny compared to the site.
  const [largestElements] = root.children;

  function writeTile({ bounds, elements, children }: OctreeNode<IfcElement>, minError = 0): Tile {
    const boundingVolume = { box: toZUpBox(bounds) };
    if (children.length > 0) {
      const tiles = children.map((child) =>
        writeTile(child, child === largestElements ? sizeOf(root.bounds) : minError),
      );
      const geometricError = Math.max(...tiles.map((tile) => tile.geometricError));
      return { boundingVolume, geometricError, refine: 'ADD', children: tiles };
    }

    const uri = `tile_${files.length}.glb`;
    files.push({ name: uri, data: writeGlb(elements) });
    // The viewer loads the children of a tile whose error is large enough on the screen. So the
    // content needs a parent of its own, with the size of the largest element as the error.
    return {
      boundingVolume,
      geometricError: Math.max(minError, ...elements.map((element) => sizeOf(element.bounds))),
      refine: 'ADD',
      children: [{ boundingVolume, geometricError: 0, refine: 'ADD', content: { uri } }],
    };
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
  return [{ name: 'tileset.json', data }, ...files];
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
