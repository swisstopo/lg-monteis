import { AabbZUp } from './aabb';
import { applyDebugElementFilter } from './debug-element-filter';
import { IfcElement } from './ifc-element';

function elementNamed(name: string): IfcElement {
  return {
    globalId: 'GUID',
    ifcType: 'IfcWall',
    name,
    positions: new Float32Array(),
    normals: new Float32Array(),
    indices: new Uint32Array(),
    baseColor: [0.7, 0.7, 0.7, 1],
    bounds: new AabbZUp(),
    properties: undefined,
  };
}

describe('applyDebugElementFilter', () => {
  it('keeps only elements whose name contains the configured filter', () => {
    const matching = elementNamed(`1 - rock`);
    const other = elementNamed('unrelated element');

    const result = applyDebugElementFilter([matching, other], 'rock');

    expect(result).toEqual([matching]);
  });

  it('throws a descriptive error when nothing matches', () => {
    expect(() => applyDebugElementFilter([elementNamed('unrelated element')], 'rock')).toThrow(
      /matched no elements/,
    );
  });
});
