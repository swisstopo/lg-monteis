import { Box3, Matrix4 } from 'three';
import { writeGlb } from './gltf-writer';
import { IfcElement } from './ifc-element';

/** A triangle whose name has the given value. */
function triangle(name: string): IfcElement {
  // prettier-ignore
  const vertices = new Float32Array([
    0, 0, 0, 0, 0, 1,
    2, 0, 0, 0, 0, 1,
    0, 3, 0, 0, 0, 1,
  ]);
  const geometry = { vertices, indices: new Uint32Array([0, 1, 2]) };
  return {
    ifcType: 'IfcWall',
    properties: { expressID: 1, type: 1, Name: { value: name } } as IfcElement['properties'],
    parts: [{ geometry, transform: new Matrix4(), color: [1, 1, 1, 1] }],
    bounds: new Box3(),
  };
}

describe('writeGlb', () => {
  // GLTFLoader accepts all of these mistakes, other viewers do not. Four lengths, as the JSON is
  // padded to a multiple of 4 bytes, and an umlaut has more bytes than characters.
  it.each(['ü', 'üb', 'übe', 'über'])('writes a valid binary glTF for the name %s', (name) => {
    const glb = writeGlb([triangle(name)]);

    const view = new DataView(glb);
    const uint32 = (offset: number) => view.getUint32(offset, true);
    const jsonLength = uint32(12);
    const binStart = 20 + jsonLength;
    expect([uint32(0), uint32(4), uint32(8)]).toEqual([0x46546c67, 2, glb.byteLength]);
    expect(jsonLength % 4).toBe(0);
    expect(uint32(16)).toBe(0x4e4f534a);
    expect(uint32(binStart)).toBe(glb.byteLength - binStart - 8);
    expect(uint32(binStart + 4)).toBe(0x004e4942);

    const gltf = JSON.parse(new TextDecoder().decode(new Uint8Array(glb, 20, jsonLength)));
    expect(gltf.meshes[0].extras.ifcProperties.Name.value).toBe(name);
    expect(gltf.buffers).toEqual([{ byteLength: 3 * 24 + 3 * 4 }]);
    expect(gltf.bufferViews).toEqual([
      { buffer: 0, byteOffset: 0, byteLength: 72, byteStride: 24, target: 34962 },
      { buffer: 0, byteOffset: 72, byteLength: 12, target: 34963 },
    ]);
    const { attributes, indices } = gltf.meshes[0].primitives[0];
    const vector = { bufferView: 0, componentType: 5126, type: 'VEC3', count: 3 };
    expect(gltf.accessors[attributes.POSITION]).toEqual({
      ...vector,
      min: [0, 0, 0],
      max: [2, 3, 0],
    });
    expect(gltf.accessors[attributes.NORMAL]).toEqual({ ...vector, byteOffset: 12 });
    expect(gltf.accessors[indices]).toEqual({
      bufferView: 1,
      componentType: 5125,
      type: 'SCALAR',
      count: 3,
    });
  });
});
