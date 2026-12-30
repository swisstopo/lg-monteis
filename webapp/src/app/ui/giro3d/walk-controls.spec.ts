import Instance from '@giro3d/giro3d/core/Instance.js';
import { CoordinateSystem } from '@giro3d/giro3d/core/geographic/CoordinateSystem.js';
import { BackSide, BoxGeometry, Group, Mesh, MeshBasicMaterial, Object3D, Vector3 } from 'three';
import { MapControls } from 'three/examples/jsm/controls/MapControls.js';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { WalkControls } from './walk-controls';

const EYE_HEIGHT = 1.7;
const ABOVE = new Vector3(0, -5, 50);

describe('WalkControls', () => {
  let instance: Instance;
  let mapControls: MapControls;
  let walk: WalkControls;
  let ground: Group;

  const camera = () => instance.view.camera;
  /** Moves the camera like the first person controls do, one step per frame. */
  const step = (x: number, y: number, times = 1) => {
    for (let i = 0; i < times; i++) {
      camera().position.x += x;
      camera().position.y += y;
      instance.dispatchEvent({ type: 'after-camera-update' } as never);
    }
  };
  const box = (size: [number, number, number], z: number, ifcType: string, inside = false) => {
    const material = new MeshBasicMaterial(inside ? { side: BackSide } : {});
    const mesh = new Mesh(new BoxGeometry(...size), material);
    mesh.position.z = z;
    mesh.userData = { ifcType };
    return mesh;
  };

  beforeEach(() => {
    const target = document.createElement('div');
    target.style.cssText = 'width:100px;height:100px';
    document.body.append(target);
    instance = new Instance({ target, crs: CoordinateSystem.epsg3857 });
    mapControls = new MapControls(instance.view.camera, instance.domElement);
    instance.view.setControls(mapControls);
    camera().position.copy(ABOVE);
    camera().lookAt(0, 0, 0);

    // a tunnel along the x axis, 40 m long, 4 m wide, its floor at 0 and its roof at 4
    ground = new Group();
    ground.add(box([40, 4, 4], 2, 'TUNNEL', true), box([41, 5, 5], 2, 'TUNNEL'));
    ground.updateMatrixWorld(true);
    walk = new WalkControls(instance, mapControls);
  });

  afterEach(() => {
    walk.stop();
    mapControls.dispose();
    instance.dispose();
    document.querySelectorAll('body > div[style*="100px"]').forEach((div) => div.remove());
  });

  const start = (on: Object3D = ground) => walk.start(on, new Vector3(0, 0, 4.5));

  it('starts at eye level on the floor and not on the roof, looking along the tunnel', () => {
    expect(start()).toBe(true);

    expect(camera().position.z).toBeCloseTo(EYE_HEIGHT);
    expect(Math.abs(camera().getWorldDirection(new Vector3()).x)).toBeCloseTo(1);
  });

  it('does not start where there is no floor', () => {
    expect(start(new Group())).toBe(false);
    expect(mapControls.enabled).toBe(true);
    expect(camera().position).toEqual(ABOVE);
  });

  it('stops in front of walls, in every direction', () => {
    start();
    const { y } = camera().position;
    step(0.1, 0.05, 100);
    step(0, 0.1, 100);
    expect(camera().position.y).toBeGreaterThan(y);
    expect(camera().position.y).toBeLessThan(1.9);

    step(0, -0.1, 100);
    expect(camera().position.y).toBeGreaterThan(-1.9);
  });

  it('keeps the height, even with objects on the floor or below it', () => {
    ground.add(box([10, 4, 0.4], 0.2, 'CABINET'), box([10, 4, 0.4], -0.3, 'BOREHOLE'));
    ground.updateMatrixWorld(true);
    start();
    camera().position.z += 1;
    step(0.1, 0, 100);

    expect(camera().position.x).toBeGreaterThan(8);
    expect(camera().position.z).toBeCloseTo(EYE_HEIGHT);
  });

  it('returns to the previous view', () => {
    start();
    expect(mapControls.enabled).toBe(false);
    walk.stop();

    expect(camera().position).toEqual(ABOVE);
    expect(mapControls.enabled).toBe(true);
    expect(instance.view.controls).toBe(mapControls);
  });
});
