/** Axis-aligned bounding box in the (already Y-up converted) tile coordinate space. Mirrors
 * tiling/src/geometry/Aabb.h so the browser-side tiler and the native monteis-tiling binary
 * produce equivalent tilesets. */
export class Aabb {
  min: [number, number, number] = [Infinity, Infinity, Infinity];
  max: [number, number, number] = [-Infinity, -Infinity, -Infinity];

  constructor(min?: [number, number, number], max?: [number, number, number]) {
    if (min != null && max != null) {
      this.min = [...min];
      this.max = [...max];
    }
  }

  isEmpty(): boolean {
    return this.min[0] > this.max[0];
  }

  expandByPoint(x: number, y: number, z: number): void {
    this.min[0] = Math.min(this.min[0], x);
    this.min[1] = Math.min(this.min[1], y);
    this.min[2] = Math.min(this.min[2], z);
    this.max[0] = Math.max(this.max[0], x);
    this.max[1] = Math.max(this.max[1], y);
    this.max[2] = Math.max(this.max[2], z);
  }

  expandByAabb(other: this): void {
    if (other.isEmpty()) {
      return;
    }
    this.expandByPoint(...other.min);
    this.expandByPoint(...other.max);
  }

  shift(offsetX: number, offsetY: number, offsetZ: number) {
    this.min = [this.min[0] - offsetX, this.min[1] - offsetY, this.min[2] - offsetZ];
    this.max = [this.max[0] - offsetX, this.max[1] - offsetY, this.max[2] - offsetZ];
  }

  get center(): [number, number, number] {
    return [
      (this.min[0] + this.max[0]) * 0.5,
      (this.min[1] + this.max[1]) * 0.5,
      (this.min[2] + this.max[2]) * 0.5,
    ];
  }

  get halfExtents(): [number, number, number] {
    return [
      (this.max[0] - this.min[0]) * 0.5,
      (this.max[1] - this.min[1]) * 0.5,
      (this.max[2] - this.min[2]) * 0.5,
    ];
  }

  get diagonalLength(): number {
    const dx = this.max[0] - this.min[0];
    const dy = this.max[1] - this.min[1];
    const dz = this.max[2] - this.min[2];
    return Math.sqrt(dx * dx + dy * dy + dz * dz);
  }
}

export class AabbZUp extends Aabb {
  get boundingVolume(): unknown {
    const c = this.center;
    const half = this.halfExtents;
    return {
      box: [c[0], c[1], c[2], half[0], 0, 0, 0, half[1], 0, 0, 0, half[2]],
    };
  }
}

export class AabbYUp extends Aabb {
  transformToZUp(): AabbZUp {
    // x'=x, y'=-z, z'=y
    return new AabbZUp(
      [this.min[0], -this.min[2], this.min[1]],
      [this.max[0], -this.max[2], this.max[1]],
    );
  }
}
