import { Box3, Vector3 } from 'three';
import { IfcElement, MeshGeometry } from './ifc-element';

const GLB_MAGIC = 0x46546c67; // "glTF"
const CHUNK_TYPE_JSON = 0x4e4f534a; // "JSON"
const CHUNK_TYPE_BIN = 0x004e4942; // "BIN\0"
const FLOAT = 5126;
const UNSIGNED_INT = 5125;
const ARRAY_BUFFER = 34962;
const ELEMENT_ARRAY_BUFFER = 34963;

/** x, y, z, normal x, normal y, normal z as float32. */
const VERTEX_BYTES = 24;

/**
 * Writes one binary glTF (.glb) tile: a node with its own mesh per part of an element, carrying
 * the IFC metadata in `extras` (three's `userData`). Parts of the same shape share its data.
 */
export function writeGlb(elements: IfcElement[]): ArrayBuffer {
  // only float32 and uint32 arrays, so everything is 4-byte aligned as glTF requires
  const chunks: (Float32Array | Uint32Array)[] = [];
  let binLength = 0;
  const bufferViews: object[] = [];
  const accessors: object[] = [];
  const materials: object[] = [];
  const meshes: object[] = [];
  const nodes: object[] = [];

  function addBufferView(data: Float32Array | Uint32Array, layout: object): number {
    chunks.push(data);
    const bufferView = { buffer: 0, byteOffset: binLength, byteLength: data.byteLength, ...layout };
    binLength += data.byteLength;
    return bufferViews.push(bufferView) - 1;
  }

  function addGeometry({ vertices, indices }: MeshGeometry): object {
    const vertexView = addBufferView(vertices, {
      byteStride: VERTEX_BYTES,
      target: ARRAY_BUFFER,
    });
    const indexView = addBufferView(indices, { target: ELEMENT_ARRAY_BUFFER });
    const vector = {
      bufferView: vertexView,
      componentType: FLOAT,
      type: 'VEC3',
      count: vertices.byteLength / VERTEX_BYTES,
    };
    const { min, max } = localBounds(vertices);
    const position = accessors.push({ ...vector, min: min.toArray(), max: max.toArray() }) - 1;
    const normal = accessors.push({ ...vector, byteOffset: VERTEX_BYTES / 2 }) - 1;
    const index = accessors.push({
      bufferView: indexView,
      componentType: UNSIGNED_INT,
      type: 'SCALAR',
      count: indices.length,
    });
    return { attributes: { POSITION: position, NORMAL: normal }, indices: index - 1 };
  }

  const primitives = new Map<MeshGeometry, object>();
  for (const { ifcType, properties, parts } of elements) {
    for (const { geometry, transform, color } of parts) {
      const primitive = primitives.get(geometry) ?? addGeometry(geometry);
      primitives.set(geometry, primitive);

      // never shared: the viewer highlights a part by changing the color of its material
      const material = materials.push({
        pbrMetallicRoughness: { baseColorFactor: color, metallicFactor: 0, roughnessFactor: 1 },
        alphaMode: color[3] < 1 ? 'BLEND' : 'OPAQUE',
      });
      const mesh = meshes.push({
        primitives: [{ ...primitive, material: material - 1 }],
        extras: { ifcProperties: properties, ifcType },
      });
      nodes.push({ mesh: mesh - 1, matrix: transform.elements });
    }
  }

  let json = JSON.stringify({
    asset: { version: '2.0', generator: 'monteis-tiling-web' },
    buffers: [{ byteLength: binLength }],
    bufferViews,
    accessors,
    materials,
    meshes,
    nodes,
    scenes: [{ nodes: nodes.map((_, node) => node) }],
    scene: 0,
  });
  const encoder = new TextEncoder();
  json += ' '.repeat((4 - (encoder.encode(json).length % 4)) % 4);
  const jsonBytes = encoder.encode(json);

  const binStart = 20 + jsonBytes.length + 8;
  const glb = new Uint8Array(binStart + binLength);
  const view = new DataView(glb.buffer);
  const header = [GLB_MAGIC, 2, glb.length, jsonBytes.length, CHUNK_TYPE_JSON];
  header.forEach((value, i) => view.setUint32(i * 4, value, true));
  glb.set(jsonBytes, 20);
  view.setUint32(binStart - 8, binLength, true);
  view.setUint32(binStart - 4, CHUNK_TYPE_BIN, true);

  let offset = binStart;
  for (const chunk of chunks) {
    glb.set(new Uint8Array(chunk.buffer, chunk.byteOffset, chunk.byteLength), offset);
    offset += chunk.byteLength;
  }
  return glb.buffer;
}

function localBounds(vertices: Float32Array): Box3 {
  const bounds = new Box3();
  const vector = new Vector3();
  for (let i = 0; i < vertices.length; i += VERTEX_BYTES / vertices.BYTES_PER_ELEMENT) {
    bounds.expandByPoint(vector.fromArray(vertices, i));
  }
  return bounds;
}
