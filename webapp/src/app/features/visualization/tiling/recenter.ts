import { IfcElement, RawIfcElement } from './ifc-element';

/**
 * Shifts every element so the model's horizontal center sits at x=0/z=0 and its lowest point
 * sits at y=0, and only then truncates positions down to the float32 {@link IfcElement} needs.
 *
 * This matters beyond just centering the view: IFC files authored against a real site/project
 * coordinate system routinely carry absolute coordinates in the hundreds of thousands of units.
 * Truncating those large absolute values straight to float32 would leave only a handful of
 * significant digits for the model's actual (much smaller) extent, which shows up as jittery
 * geometry and a camera/controls target that doesn't line up with what's rendered - so this
 * takes {@link RawIfcElement}s (still full double precision) in, subtracts the offset while
 * still in double precision, and only then produces the final float32 {@link IfcElement}s.
 */
export function recenterElements(
  elements: RawIfcElement[],
  globalOffset: [number, number, number],
): IfcElement[] {
  if (elements.length === 0) {
    return [];
  }

  const [offsetX, offsetY, offsetZ] = globalOffset;

  return elements.map((element) => {
    const positions = new Float32Array(element.positions.length);
    for (let i = 0; i + 2 < positions.length; i += 3) {
      positions[i] = element.positions[i] - offsetX;
      positions[i + 1] = element.positions[i + 1] - offsetZ;
      positions[i + 2] = element.positions[i + 2] + offsetY;
    }
    element.bounds.shift(offsetX, offsetY, offsetZ);

    return {
      ...element,
      positions,
    };
  });
}
