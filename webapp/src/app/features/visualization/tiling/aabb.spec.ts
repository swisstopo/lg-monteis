import { Aabb, AabbYUp, AabbZUp } from './aabb';

describe('aabb', () => {
  it('is empty until a point is added', () => {
    const bounds = new Aabb();
    expect(bounds.isEmpty()).toBe(true);

    bounds.expandByPoint(1, 2, 3);
    expect(bounds.isEmpty()).toBe(false);
  });

  it('computes center, half extents and diagonal length of a unit-ish box', () => {
    const bounds = new Aabb();
    bounds.expandByPoint(0, 0, 0);
    bounds.expandByPoint(2, 4, 6);

    expect(bounds.center).toEqual([1, 2, 3]);
    expect(bounds.halfExtents).toEqual([1, 2, 3]);
    expect(bounds.diagonalLength).toBeCloseTo(Math.sqrt(4 + 16 + 36));
  });

  it('expands to cover another box, ignoring empty ones', () => {
    const a = new Aabb();
    a.expandByPoint(0, 0, 0);
    a.expandByPoint(1, 1, 1);

    const b = new Aabb();
    b.expandByPoint(5, 5, 5);

    a.expandByAabb(b);
    expect(a.min).toEqual([0, 0, 0]);
    expect(a.max).toEqual([5, 5, 5]);

    const beforeEmptyMerge = { min: [...a.min], max: [...a.max] };
    a.expandByAabb(new Aabb());
    expect(a).toEqual(beforeEmptyMerge);
  });

  it('shifts by an offset', () => {
    const a = new Aabb([0, 0, 0], [1, 1, 1]);
    expect(a.center).toEqual([0.5, 0.5, 0.5]);

    a.shift(1, 1, 1);
    expect(a.center).toEqual([-0.5, -0.5, -0.5]);

    expect(a.min).toEqual([-1, -1, -1]);
  });

  describe('in z-up convention', () => {
    it('computes its bounding volume', () => {
      const a = new AabbZUp();
      a.expandByPoint(0, 0, 0);
      a.expandByPoint(1, 1, 1);

      expect(a.boundingVolume).toEqual({ box: [0.5, 0.5, 0.5, 0.5, 0, 0, 0, 0.5, 0, 0, 0, 0.5] });
    });
  });

  describe('in y-up convention', () => {
    it('can be transformed to z-up', () => {
      const a = new AabbYUp([0, 0, 0], [1, 2, 3]);

      const aZup: AabbZUp = a.transformToZUp();
      expect(aZup.boundingVolume).toEqual({ box: [0.5, -1.5, 1, 0.5, 0, 0, 0, -1.5, 0, 0, 0, 1] });
    });
  });
});
