import { Box3, Vector3 } from 'three';
import { buildOctree, buildOctreePerSize, OctreeNode } from './octree';

interface Item {
  bounds: Box3;
}

function itemAt(x: number, y: number, z: number): Item {
  return { bounds: new Box3().setFromCenterAndSize(new Vector3(x, y, z), new Vector3(1, 1, 1)) };
}

function leavesOf(node: OctreeNode<Item>): Item[][] {
  return node.children.length === 0 ? [node.elements] : node.children.flatMap(leavesOf);
}

function depthOf(node: OctreeNode<Item>): number {
  return Math.max(0, ...node.children.map((child) => depthOf(child) + 1));
}

describe('buildOctree', () => {
  const corners = [-10, 10].flatMap((x) =>
    [-10, 10].flatMap((y) => [-10, 10].map((z) => itemAt(x, y, z))),
  );

  it('keeps everything in one leaf up to the element limit', () => {
    const root = buildOctree(corners, { maxElementsPerTile: 8, maxDepth: 8 });

    expect(root.children).toEqual([]);
    expect(root.elements).toEqual(corners);
    expect(root.bounds).toEqual(new Box3().setFromArray([-10.5, -10.5, -10.5, 10.5, 10.5, 10.5]));
  });

  it('puts every element in exactly one leaf', () => {
    const root = buildOctree(corners, { maxElementsPerTile: 1, maxDepth: 8 });

    expect(root.elements).toEqual([]);
    expect(leavesOf(root)).toHaveLength(8);
    expect(new Set(leavesOf(root).flat())).toEqual(new Set(corners));
  });

  it('stops at the maximum depth', () => {
    const row = Array.from({ length: 64 }, (_, x) => itemAt(x, 0, 0));

    expect(depthOf(buildOctree(row, { maxElementsPerTile: 1, maxDepth: 8 }))).toBe(6);
    expect(depthOf(buildOctree(row, { maxElementsPerTile: 1, maxDepth: 2 }))).toBe(2);
  });

  it('does not split elements that share their center', () => {
    const same = [itemAt(1, 1, 1), itemAt(1, 1, 1)];

    expect(buildOctree(same, { maxElementsPerTile: 1, maxDepth: 8 }).elements).toEqual(same);
  });
});

describe('buildOctreePerSize', () => {
  const bar = (size: number): Item => ({
    bounds: new Box3().setFromCenterAndSize(new Vector3(size, 0, 0), new Vector3(size, 0, 0)),
  });

  it('separates large, medium and small elements, even if they would fit in one leaf', () => {
    const [large, limit, medium, small, flat] = [100, 8, 7.9, 1.9, 0].map(bar);
    const root = buildOctreePerSize([small, large, flat, medium, limit], {
      maxElementsPerTile: 50,
      maxDepth: 8,
    });

    expect(leavesOf(root)).toEqual([[large, limit], [medium], [small, flat]]);
    expect(root.bounds).toEqual(new Box3(new Vector3(0, 0, 0), new Vector3(150, 0, 0)));
  });
});
