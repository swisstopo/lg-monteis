import { Box3, Matrix3, Matrix4, Quaternion, Vector3 } from 'three';
import { IfcAPI, IFCELEMENT, IFCFEATUREELEMENTSUBTRACTION, PlacedGeometry } from 'web-ifc';
import { IfcElement, MeshGeometry, MeshPart } from './ifc-element';

const GEOM_TRIANGLES = 0;
/** Position and normal. */
const FLOATS_PER_VERTEX = 6;

export interface ExtractionResult {
  elements: IfcElement[];
  /** World position (Y-up) that all element coordinates are relative to. */
  origin: Vector3;
  /** Elements that have a shape in the file, but for which web-ifc produced no triangles. */
  skippedExpressIds: number[];
}

/** Triangulates all elements of an open web-ifc model. */
export function extractElements(api: IfcAPI, modelID: number): ExtractionResult {
  const elements: IfcElement[] = [];
  const extractedIds = new Set<number>();
  const expectedIds = shapedElementIds(api, modelID);
  const readGeometry = geometryReader(api, modelID);
  // Site coordinates are too large for float32, so everything is placed relative to the first
  // vertex of the model.
  // shortcut: loses sub-millimetre detail ~10 km from that vertex, use one origin per tile then
  let origin: Vector3 | undefined;

  function extractPart(placed: PlacedGeometry): MeshPart | null {
    // lines and points, e.g. of annotations
    if (placed.geomType !== GEOM_TRIANGLES) return null;
    const geometry = readGeometry(placed.geometryExpressID);
    if (!geometry) return null;

    const transform = new Matrix4().fromArray(placed.flatTransformation);
    origin ??= new Vector3().fromArray(geometry.vertices).applyMatrix4(transform);
    transform.setPosition(new Vector3().setFromMatrixPosition(transform).sub(origin));

    const { x, y, z, w } = placed.color;
    return {
      // a glTF node cannot skew, and for a mirrored one web-ifc already turned the triangles
      // around, which a glTF viewer would do again
      ...(isSkewed(transform) || transform.determinant() < 0
        ? { geometry: applyTransform(geometry, transform), transform: new Matrix4() }
        : { geometry, transform }),
      color: [x, y, z, w],
    };
  }

  api.StreamAllMeshes(modelID, (mesh) => {
    try {
      const parts: MeshPart[] = [];
      for (let i = 0; i < mesh.geometries.size(); i++) {
        const part = extractPart(mesh.geometries.get(i));
        if (part) parts.push(part);
      }
      if (parts.length === 0) return;

      const line = api.GetLine(modelID, mesh.expressID);
      elements.push({
        ifcType: api.GetNameFromTypeCode(line.type),
        properties: line,
        parts,
        bounds: boundsOf(parts),
      });
      extractedIds.add(mesh.expressID);
    } catch (error) {
      expectedIds.add(mesh.expressID);
      console.warn(`IFC element ${mesh.expressID} could not be triangulated`, error);
    }
  });

  return {
    elements,
    origin: origin ?? new Vector3(),
    skippedExpressIds: [...expectedIds].filter((id) => !extractedIds.has(id)),
  };
}

/** web-ifc silently leaves out elements it cannot triangulate, so ask the file what to expect. */
function shapedElementIds(api: IfcAPI, modelID: number): Set<number> {
  // openings and other cut-outs have a shape, but are never drawn
  const cutOuts = new Set(api.GetLineIDsWithType(modelID, IFCFEATUREELEMENTSUBTRACTION, true));
  const ids = new Set<number>();
  for (const id of api.GetLineIDsWithType(modelID, IFCELEMENT, true)) {
    if (cutOuts.has(id)) continue;
    try {
      if (api.GetLine(modelID, id).Representation) ids.add(id);
    } catch (error) {
      // one unreadable line must not stop the whole file
      ids.add(id);
      console.warn(`IFC element ${id} could not be read`, error);
    }
  }
  return ids;
}

/** Reads geometries out of WASM memory, returning the same object for the same shape. */
function geometryReader(
  api: IfcAPI,
  modelID: number,
): (geometryExpressID: number) => MeshGeometry | null {
  // Several per id: a shape that is cut, e.g. by an opening, keeps the id of the uncut one.
  const known = new Map<number, MeshGeometry[]>();

  return (geometryExpressID) => {
    const geometry = api.GetGeometry(modelID, geometryExpressID);
    try {
      // copies, so they stay valid after the geometry is deleted
      const vertices = api.GetVertexArray(geometry.GetVertexData(), geometry.GetVertexDataSize());
      const indices = api.GetIndexArray(geometry.GetIndexData(), geometry.GetIndexDataSize());
      if (vertices.length === 0 || indices.length === 0) return null;

      const variants = known.get(geometryExpressID) ?? [];
      known.set(geometryExpressID, variants);
      let shared = variants.find(
        (variant) => isEqual(variant.indices, indices) && isEqual(variant.vertices, vertices),
      );
      if (!shared) {
        shared = { vertices, indices };
        variants.push(shared);
      }
      return shared;
    } finally {
      // WASM memory is not garbage collected
      geometry.delete();
    }
  };
}

function isEqual<T extends Float32Array | Uint32Array>(a: T, b: T): boolean {
  return a.length === b.length && a.every((value, i) => value === b[i]);
}

function isSkewed(transform: Matrix4): boolean {
  const position = new Vector3();
  const rotation = new Quaternion();
  const scale = new Vector3();
  transform.decompose(position, rotation, scale);
  const { elements } = new Matrix4().compose(position, rotation, scale);
  return elements.some((value, i) => Math.abs(value - transform.elements[i]) > 1e-6);
}

function applyTransform({ vertices, indices }: MeshGeometry, transform: Matrix4): MeshGeometry {
  const transformed = new Float32Array(vertices.length);
  const normalMatrix = new Matrix3().getNormalMatrix(transform);
  const vector = new Vector3();
  for (let i = 0; i < vertices.length; i += FLOATS_PER_VERTEX) {
    vector.fromArray(vertices, i).applyMatrix4(transform).toArray(transformed, i);
    vector
      .fromArray(vertices, i + 3)
      .applyNormalMatrix(normalMatrix)
      .toArray(transformed, i + 3);
  }
  return { vertices: transformed, indices };
}

function boundsOf(parts: MeshPart[]): Box3 {
  const bounds = new Box3();
  const vector = new Vector3();
  for (const { geometry, transform } of parts) {
    for (let i = 0; i < geometry.vertices.length; i += FLOATS_PER_VERTEX) {
      bounds.expandByPoint(vector.fromArray(geometry.vertices, i).applyMatrix4(transform));
    }
  }
  return bounds;
}
