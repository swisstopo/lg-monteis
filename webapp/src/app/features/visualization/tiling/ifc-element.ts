import { Box3, Matrix4 } from 'three';
import type { IfcLineObject } from 'web-ifc';

/** Triangles in their own local axes. The same object is shared by all parts with that shape. */
export interface MeshGeometry {
  /** x, y, z, normal x, normal y, normal z per vertex. */
  vertices: Float32Array;
  /** Triangle list. */
  indices: Uint32Array;
}

/** One single-coloured piece of an element. */
export interface MeshPart {
  geometry: MeshGeometry;
  /** Places the geometry, Y-up and relative to the model's origin. Never skewed or mirrored. */
  transform: Matrix4;
  /** RGBA, 0 to 1. */
  color: [number, number, number, number];
}

export interface IfcElement {
  /** E.g. IfcWall. */
  ifcType: string;
  /** The direct attributes, e.g. GlobalId and Name. No property sets. */
  properties: IfcLineObject;
  parts: MeshPart[];
  /** Y-up, relative to the model's origin. */
  bounds: Box3;
}
