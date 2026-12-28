import { Box3, Vector3 } from 'three';

export interface OctreeConfig {
  /** A node is not split further once it holds this many or fewer elements. */
  maxElementsPerTile: number;
  /** Depth limit, whatever the number of elements. */
  maxDepth: number;
}

/** Only leaves hold elements, the other nodes just group their children. */
export interface OctreeNode<T> {
  bounds: Box3;
  elements: T[];
  children: OctreeNode<T>[];
}

/** Splits at the center of the bounding box, each element goes whole to the octant of its center. */
export function buildOctree<T extends { bounds: Box3 }>(
  elements: T[],
  config: OctreeConfig,
  depth = 0,
): OctreeNode<T> {
  const bounds = elements.reduce((box, element) => box.union(element.bounds), new Box3());
  const leaf = { bounds, elements, children: [] };
  if (elements.length <= config.maxElementsPerTile || depth >= config.maxDepth) return leaf;

  const middle = bounds.getCenter(new Vector3());
  const center = new Vector3();
  const octants: T[][] = Array.from({ length: 8 }, () => []);
  for (const element of elements) {
    element.bounds.getCenter(center);
    const octant =
      (center.x >= middle.x ? 1 : 0) +
      (center.y >= middle.y ? 2 : 0) +
      (center.z >= middle.z ? 4 : 0);
    octants[octant].push(element);
  }

  const filled = octants.filter((octant) => octant.length > 0);
  // all centers in one octant, splitting again would not separate them either
  if (filled.length === 1) return leaf;

  return {
    bounds,
    elements: [],
    children: filled.map((octant) => buildOctree(octant, config, depth + 1)),
  };
}
