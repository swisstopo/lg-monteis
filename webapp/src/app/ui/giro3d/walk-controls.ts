import FirstPersonControls from '@giro3d/giro3d/controls/FirstPersonControls.js';
import type Instance from '@giro3d/giro3d/core/Instance.js';
import { Object3D, PerspectiveCamera, Raycaster, Vector3 } from 'three';
import type { MapControls } from 'three/examples/jsm/controls/MapControls.js';

// all in meters
const EYE_HEIGHT = 1.7;
const SPEED_PER_SECOND = 4;
// every check takes about 30 ms on the lab model
const FLOOR_CHECK_DISTANCE = 0.5;
const WALL_DISTANCE = 1;
// cosine, about 25 degrees
const SAME_DIRECTION = 0.9;
// the edges of the floor are sloped
const MAX_STEP = 1;
const MAX_DROP = 10;
const MAX_ROOM_HEIGHT = 10;
const VIEW_DISTANCE = 100;
// otherwise walls next to us are cut open
const NEAREST_VIEW = 0.1;

const UP = new Vector3(0, 0, 1);
const DOWN = new Vector3(0, 0, -1);

/** Walks through the model at eye level, instead of rotating around it with the map controls. */
export class WalkControls {
  private readonly firstPerson: FirstPersonControls;
  private readonly camera: PerspectiveCamera;
  private readonly raycaster = new Raycaster();
  /** The last place where we checked the floor. */
  private readonly checked = new Vector3();
  private readonly checkedDirection = new Vector3();
  private readonly previous = new Vector3();
  private floorType: unknown;
  private ground: Object3D | null = null;
  private restore: (() => void) | null = null;

  constructor(
    private readonly instance: Instance,
    private readonly mapControls: MapControls,
  ) {
    this.camera = instance.view.camera as PerspectiveCamera;
    this.firstPerson = new FirstPersonControls(instance, {
      moveSpeed: SPEED_PER_SECOND,
      focusOnClick: true,
    });
    this.firstPerson.enabled = false;
    // after the first person controls, which listen to the same event and move the camera
    instance.addEventListener('after-camera-update', () => this.stayOnFloor());
    // the key up event goes elsewhere then, and we would walk on forever
    instance.domElement.addEventListener('blur', () => this.firstPerson['_moves'].clear());
  }

  /** @returns false if there is no floor at the given point */
  start(ground: Object3D, point: Vector3): boolean {
    const { camera, instance, mapControls } = this;
    // towards the camera, as the point can be on a wall
    const start = camera.position.clone().sub(point).setLength(1).add(point);
    // The first one is the top of the tunnel when clicked from above, or a cabinet. A floor
    // belongs to the same type of element as the ceiling above it.
    const floor = this.floorsBelow(ground, start).find(({ object, point }) =>
      this.cast(ground, point.clone().addScaledVector(UP, EYE_HEIGHT), UP, MAX_ROOM_HEIGHT).some(
        (ceiling) => ceiling.object.userData['ifcType'] === object.userData['ifcType'],
      ),
    );
    if (!floor) return false;
    start.z = floor.point.z + EYE_HEIGHT;
    this.floorType = floor.object.userData['ifcType'];

    const position = camera.position.clone();
    const { fov } = camera;
    const { minNearPlane, maxFarPlane } = instance.view;
    this.restore = () => {
      camera.position.copy(position);
      camera.fov = fov;
      instance.view.minNearPlane = minNearPlane;
      instance.view.maxFarPlane = maxFarPlane;
    };

    this.ground = ground;
    this.checked.copy(start);
    this.checkedDirection.set(0, 0, 0);
    this.previous.copy(start);
    camera.position.copy(start);
    camera.lookAt(start.clone().add(this.longestView(ground, start)));
    instance.view.minNearPlane = NEAREST_VIEW;
    instance.view.maxFarPlane = VIEW_DISTANCE;
    // even when disabled, the map controls would reset the camera on every update
    instance.view.setControls(null);
    mapControls.enabled = false;
    this.firstPerson.reset();
    this.firstPerson.enabled = true;
    instance.domElement.focus();
    instance.notifyChange(camera);
    return true;
  }

  stop(): void {
    if (!this.restore) return;
    this.firstPerson['_moves'].clear();
    this.firstPerson.enabled = false;
    this.ground = null;
    this.restore();
    this.restore = null;
    this.mapControls.enabled = true;
    this.instance.view.setControls(this.mapControls);
    this.camera.lookAt(this.mapControls.target);
    this.instance.notifyChange(this.camera);
  }

  private stayOnFloor(): void {
    if (!this.ground) return;
    const { position } = this.camera;
    const { checked, checkedDirection, previous } = this;
    // looking up or down must not change the height
    position.z = previous.z;
    const direction = position.clone().sub(previous).normalize();
    if (direction.lengthSq() === 0) return;

    if (
      position.distanceTo(checked) >= FLOOR_CHECK_DISTANCE ||
      direction.dot(checkedDirection) < SAME_DIRECTION
    ) {
      const ahead = position.clone().addScaledVector(direction, WALL_DISTANCE);
      const lastFloor = previous.z - EYE_HEIGHT;
      // not simply the first one: boreholes and cabinets are below us as well
      const floor = this.floorsBelow(this.ground, ahead).find(
        ({ object, point }) =>
          object.userData['ifcType'] === this.floorType &&
          Math.abs(point.z - lastFloor) <= MAX_STEP,
      );
      if (!floor) {
        // shortcut: only walls stop us, check for other objects in the way if that is confusing
        position.copy(previous);
        return;
      }
      position.z = floor.point.z + EYE_HEIGHT;
      checked.copy(position);
      checkedDirection.copy(direction);
    }
    previous.copy(position);
  }

  private floorsBelow(ground: Object3D, from: Vector3) {
    return this.cast(ground, from, DOWN, MAX_DROP);
  }

  /** So that we start looking along the tunnel, not at its wall. */
  private longestView(ground: Object3D, from: Vector3): Vector3 {
    const views = Array.from({ length: 16 }, (_, i) => {
      const direction = new Vector3(1, 0, 0).applyAxisAngle(UP, (i * Math.PI) / 8);
      const distance = this.cast(ground, from, direction, VIEW_DISTANCE)[0]?.distance;
      return { direction, distance: distance ?? 0 };
    });
    return views.reduce((a, b) => (b.distance > a.distance ? b : a)).direction;
  }

  private cast(ground: Object3D, from: Vector3, direction: Vector3, far: number) {
    this.raycaster.set(from, direction);
    this.raycaster.far = far;
    return this.raycaster.intersectObject(ground, true);
  }
}
