import { Box3 } from 'three';

/** One triangulated, single-coloured piece of an element. Y-up, relative to the model's origin. */
export interface MeshPart {
  /** Flat xyz triples. */
  positions: Float32Array;
  /** Flat xyz triples, one per position. */
  normals: Float32Array;
  /** Triangle list. */
  indices: Uint32Array;
  /** RGBA, 0 to 1. */
  color: [number, number, number, number];
  bounds: Box3;
}

export interface IfcElement {
  globalId: string;
  ifcClass: string;
  name: string;
  parts: MeshPart[];
  bounds: Box3;
}
