import {
  AfterViewInit,
  Component,
  computed,
  effect,
  ElementRef,
  input,
  OnDestroy,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatProgressSpinner } from '@angular/material/progress-spinner';
import { MatTooltipModule } from '@angular/material/tooltip';
import { SensorParameterRowResponseDto } from '@core/generated';
import Instance from '@giro3d/giro3d/core/Instance.js';
import { CoordinateSystem } from '@giro3d/giro3d/core/geographic/CoordinateSystem.js';
import Tiles3D from '@giro3d/giro3d/entities/Tiles3D.js';
import { TranslatePipe } from '@ngx-translate/core';
import { InlineMessage } from '@ui/inline-message/inline-message';
import {
  AmbientLight,
  Color,
  DirectionalLight,
  Group,
  Mesh,
  MeshLambertMaterial,
  Object3D,
  SphereGeometry,
  Vector2,
  Vector3,
} from 'three';
import { CSS2DObject } from 'three/addons/renderers/CSS2DRenderer.js';
import { MapControls } from 'three/examples/jsm/controls/MapControls.js';
import { TilesFetch, TilesFetchPlugin } from './tiles-fetch-plugin';
import { WalkControls } from './walk-controls';

const BLACK = new Color('#000');

const GIGABYTE = 2 ** 30;
const HOVER_DELAY_MS = 50;

// MON-203: should be a real angular template
function getMeshInfo(obj: Mesh) {
  const data = obj.userData;
  if (data['type'] === 'sensor') {
    return `type: sensor\nname: ${data['name']}\ncomment: ${data['comment']}`;
  } else {
    let className = data['ifcType'];
    let infos = `class: ${className}`;

    // do we have a IfcLabel?
    const name = data['ifcProperties']?.Name?.value;
    if (name) {
      infos += `\nname: ${name}`;
    }
    return infos;
  }
}

/** All parts of the same IFC element: the tiler writes a mesh per colored part, into one tile. */
function partsOf(mesh: Mesh): Mesh[] {
  const id = mesh.userData['ifcProperties']?.expressID;
  if (id === undefined || !mesh.parent) return [mesh];
  return mesh.parent.children.filter(
    (part): part is Mesh =>
      part instanceof Mesh && part.userData['ifcProperties']?.expressID === id,
  );
}

/** The same mesh for all parts of an element, so that elements can be compared. */
function elementOf(object: Object3D): Object3D {
  return object instanceof Mesh ? partsOf(object)[0] : object;
}

function createInfoDiv() {
  const domElem = document.createElement('div');
  domElem.className = 'giro3d-popup';
  return domElem;
}

@Component({
  imports: [TranslatePipe, MatButton, MatProgressSpinner, MatTooltipModule, InlineMessage],
  selector: 'app-giro3d',
  host: { '(keydown.escape)': 'stopWalking()' },
  styleUrl: './giro3d.scss',
  templateUrl: './giro3d.html',
})
export class Giro3d implements AfterViewInit, OnDestroy {
  readonly tilesetUrl = input.required<string | URL>();
  readonly sensors = input.required<SensorParameterRowResponseDto[]>();

  /**
   * Performs the tileset and tile requests, see {@link TilesFetchPlugin}.
   */
  readonly fetch = input.required<TilesFetch>();

  private readonly view = viewChild.required<ElementRef<HTMLDivElement>>('view');

  protected readonly loading = signal(true);
  protected readonly error = signal(false);

  private readonly instance = signal<Instance | null>(null);
  private readonly tileset = computed(() => {
    const tileset = new Tiles3D({
      url: this.tilesetUrl().toString(),
      // Giro3d's own fetch plugin would win over ours if not disabled.
      enableFetchPlugin: false,
      // In pixels, our tiler uses the size of the largest element in a tile as its error. So tiles
      // with only smaller elements are not loaded.
      errorTarget: 12,
    });
    // Once full, the cache silently refuses the tiles still missing in the view. The default is
    // 0.4 GB, but lab models uploaded before the tiler grouped by size have 0.57 GB in view.
    // shortcut: holds up to 2 GB in view, use coarser tiles for the distance beyond that
    tileset.tiles.lruCache.minBytesSize = 1.5 * GIGABYTE;
    tileset.tiles.lruCache.maxBytesSize = 2 * GIGABYTE;
    // Resolve the fetch function per request, and `untracked`, so that replacing it does not
    // rebuild the whole tileset.
    tileset.tiles.registerPlugin(
      new TilesFetchPlugin((url, options) => untracked(() => this.fetch())(url, options)),
    );
    return tileset;
  });
  private readonly controls = signal<MapControls | null>(null);

  protected readonly walkMode = signal<'off' | 'choosing' | 'walking'>('off');
  private walkControls: WalkControls | null = null;

  // MON-203: `sensorGroup` is a plain field while everything around it is a signal, and
  // `createSensorObject3D` is handed to `map` unbound, it only survives because it never touches
  // `this` and ignores the index/array `map` passes it
  private sensorGroup: Group | null = null;
  private readonly sensorsObj = computed(() => this.sensors().map(this.createSensorObject3D));

  private hoverTimer?: ReturnType<typeof setTimeout>;
  private _mouseMoveEventListener: ((evt: MouseEvent) => void) | null = null;
  private _mouseLeaveEventListener: (() => void) | null = null;
  private _mouseDownEventListener: ((evt: MouseEvent) => void) | null = null;
  private _mouseUpEventListener: ((evt: MouseEvent) => void) | null = null;

  constructor() {
    effect((onCleanup) => {
      // Initialize/cleanup data whenever they change tilesetUrl changes
      const tileset = this.tileset();
      const instance = this.instance();
      const controls = this.controls();
      this.loading.set(true);
      if (!instance || !controls) return;

      let cancelled = false;

      instance
        .add(tileset)
        .then(() => {
          if (cancelled) {
            instance.remove(tileset);
            return;
          }
          this.initCamera(instance, controls, tileset);
        })
        .finally(() => {
          this.loading.set(false);
        })
        .catch(this.showError.bind(this));

      onCleanup(() => {
        cancelled = true;
        this.stopWalking();
        instance.remove(tileset);
      });
    });

    effect((onCleanup) => {
      // initialize / cleanup sensors whenever the list changes
      const instance = this.instance();
      const sensorsObj = this.sensorsObj();
      if (!instance || !this.sensorGroup || !sensorsObj) return;

      // no explicit cleanup here, the `onCleanup` below already runs before every re-run
      for (let sensorObj of sensorsObj) {
        if (sensorObj) {
          this.sensorGroup.add(sensorObj);
        }
      }
      instance.notifyChange(this.sensorGroup);

      onCleanup(() => this.cleanupSensors());
    });
  }

  ngAfterViewInit(): void {
    try {
      this.initInstance();
    } catch (error) {
      this.showError(error);
    }
  }

  // MON-203: the listeners are removed after `instance.dispose()`, so they are unregistered from
  // a dom element the instance already tore down
  ngOnDestroy(): void {
    clearTimeout(this.hoverTimer);
    const instance = this.instance();
    if (instance) {
      instance.dispose();
      this.removeEventListeners(instance);
    }
    const controls = this.controls();
    if (controls) controls.dispose();
  }

  protected stopWalking(): void {
    this.walkControls?.stop();
    this.walkMode.set('off');
  }

  private cleanupSensors() {
    const instance = this.instance();
    if (!instance || !this.sensorGroup) return;
    // not `traverse`: it starts at the group itself, so the group would remove itself from the
    // scene. and we mutate `children` while iterating it, hence the copy
    for (const sensorObj of this.sensorGroup.children.slice()) {
      sensorObj.removeFromParent();
      if (sensorObj instanceof Mesh) {
        sensorObj.geometry.dispose();
        sensorObj.material.dispose();
      }
    }
    instance.notifyChange(this.sensorGroup);
  }

  private setupLights(instance: Instance) {
    const sun = new DirectionalLight('#ffffff', 1.4);
    sun.position.set(1, 0, 1).normalize();
    sun.updateMatrixWorld(true);
    instance.scene.add(sun);

    // We can look below the floor, so let's light also a bit there
    const sun2 = new DirectionalLight('#ffffff', 0.5);
    sun2.position.set(0, -1, 1);
    sun2.updateMatrixWorld();
    instance.scene.add(sun2);

    // Add ambient light
    const ambientLight = new AmbientLight(0xffffff, 1);
    instance.scene.add(ambientLight);
  }

  private setupControls(instance: Instance) {
    const controls = new MapControls(instance.view.camera, instance.domElement);
    controls.enableDamping = true;
    controls.dampingFactor = 0.25;
    instance.view.setControls(controls);
    this.controls.set(controls);
    this.walkControls = new WalkControls(instance, controls);
  }

  /**
   * MON-203: picking, highlighting, selection and the two popups all live in one function as
   * closures over mutable locals, which makes every one of them untestable on its own. belongs in
   * its own directive or service. the two `CSS2DObject` infos are added to the instance and never
   * removed either, and `canPick` is a drag guard that only reads as one once you know.
   */
  private setupPicking(instance: Instance) {
    let highlightedElem: Mesh | null = null;
    let highlightedInfo = new CSS2DObject(createInfoDiv());
    highlightedInfo.center.set(0, 0);
    instance.add(highlightedInfo);

    let selectedElem: Mesh | null = null;
    let selectedInfo = new CSS2DObject(createInfoDiv());
    selectedInfo.center.set(0, 0);
    instance.add(selectedInfo);

    let canPick = true;

    function darkenObjectColor(elem: Mesh, ratio: number) {
      if ('color' in elem.material) {
        if (!('originalColor' in elem.userData)) {
          const originalColor = elem.material.color as Color;
          elem.userData['originalColor'] = originalColor.clone();
        }
        (elem.material.color as Color).lerp(BLACK, ratio);
        // there is no cases where the material has a color but no needsUpdate
        (elem.material as MeshLambertMaterial).needsUpdate = true;
        instance.notifyChange(elem);
      }
    }

    function selectElem(elem: Mesh) {
      selectedElem = elem;
      partsOf(elem).forEach((part) => darkenObjectColor(part, 0.3));
    }

    function deselectElem() {
      if (selectedElem != null) {
        partsOf(selectedElem).forEach(resetObjectColor);
        instance.notifyChange(selectedElem);
        selectedElem = null;
      }
    }

    function highlightElem(elem: Mesh) {
      highlightedElem = elem;
      partsOf(elem).forEach((part) => darkenObjectColor(part, 0.5));
    }

    function setInfo(info3DElem: CSS2DObject, elem: Mesh, position: Vector3) {
      info3DElem.element.textContent = getMeshInfo(elem);
      info3DElem.visible = true;
      info3DElem.position.copy(position);
      info3DElem.updateMatrixWorld();
    }

    function resetInfo(info3DElem: CSS2DObject) {
      // remove content
      info3DElem.element.textContent = '';
      info3DElem.visible = false;
    }

    function resetObjectColor(elem: Mesh) {
      if (elem?.material != null && !Array.isArray(elem.material) && 'color' in elem.material) {
        elem.material.color = elem.userData['originalColor'].clone();
        elem.material.needsUpdate = true;
        instance.notifyChange(elem);
      }
    }

    function resetHighlight() {
      if (highlightedElem != null) {
        partsOf(highlightedElem).forEach(resetObjectColor);
        resetInfo(highlightedInfo);
        highlightedElem = null;
      }
    }

    const highlightAt = (coords: Vector2) => {
      const picked = instance.pickObjectsAt(coords, { sortByDistance: true });
      resetHighlight();
      if (picked.length > 0) {
        // let's consider the first one in the picking order
        // we *don't* iterate, as we don't want to highlight a sensor that would be behind another object
        const object = elementOf(picked[0].object);
        if (object === selectedElem) {
          // nothing to do
          return;
        }
        if (object instanceof Mesh) {
          // highlight object
          highlightElem(object);
          setInfo(highlightedInfo, object, picked[0].point);
        }
      }
    };
    this._mouseMoveEventListener = (event) => {
      canPick = false;
      clearTimeout(this.hoverTimer);
      // Picking takes up to 70 ms on the lab model, so not while the camera is dragged, and only
      // once the mouse rests.
      if (event.buttons !== 0) {
        resetHighlight();
        return;
      }
      const coords = instance.eventToCanvasCoords(event, new Vector2());
      this.hoverTimer = setTimeout(() => highlightAt(coords), HOVER_DELAY_MS);
    };
    this._mouseLeaveEventListener = () => {
      clearTimeout(this.hoverTimer);
      resetHighlight();
    };
    this._mouseDownEventListener = () => (canPick = true);
    this._mouseUpEventListener = (event) => {
      if (!canPick) {
        return;
      }
      const picked = instance.pickObjectsAt(event, { sortByDistance: true });
      if (this.walkMode() === 'choosing') {
        if (picked.length > 0 && this.walkControls?.start(this.tileset().object3d, picked[0].point))
          this.walkMode.set('walking');
        return;
      }
      if (picked.length == 0) {
        deselectElem();
        resetInfo(selectedInfo);
      } else {
        // let's consider the first one in the picking order
        // we *don't* iterate, as we don't want to highlight a sensor that would be behind another object
        const object = elementOf(picked[0].object);
        if (selectedElem == object) {
          // nothing to do
          return;
        }
        deselectElem();
        resetInfo(selectedInfo);
        if (object instanceof Mesh) {
          // otherwise the next mouse move resets the color of the selection
          resetHighlight();
          selectElem(object);
          setInfo(selectedInfo, object, picked[0].point);
        }
      }
    };
    instance.domElement.addEventListener('mousemove', this._mouseMoveEventListener);
    instance.domElement.addEventListener('mouseleave', this._mouseLeaveEventListener);
    instance.domElement.addEventListener('mousedown', this._mouseDownEventListener);
    instance.domElement.addEventListener('mouseup', this._mouseUpEventListener);
  }

  private initInstance() {
    const instance = new Instance({
      target: this.view().nativeElement,
      crs: CoordinateSystem.epsg3857,
      backgroundColor: 0xf6f4f4,
    });

    this.setupLights(instance);
    this.setupControls(instance);

    this.instance.set(instance);

    // set up group for sensors
    const sensorGroup = new Group();
    sensorGroup.name = 'sensorGroup';
    instance.add(sensorGroup);
    this.sensorGroup = sensorGroup;

    // set up listeners/picking/hovering etc.
    this.setupPicking(instance);
  }

  private removeEventListeners(instance: Instance) {
    if (this._mouseMoveEventListener != null) {
      instance.domElement.removeEventListener('mousemove', this._mouseMoveEventListener);
    }
    if (this._mouseLeaveEventListener != null) {
      instance.domElement.removeEventListener('mouseleave', this._mouseLeaveEventListener);
    }
    if (this._mouseDownEventListener != null) {
      instance.domElement.removeEventListener('mousedown', this._mouseDownEventListener);
    }
    if (this._mouseUpEventListener != null) {
      instance.domElement.removeEventListener('mouseup', this._mouseUpEventListener);
    }
  }

  // MON-203: sphere size, segment counts and color are magic numbers with no theming, `userData`
  // is an untyped string map shared with the ifc meshes, and returning `void` for a sensor without
  // coordinates is a silent drop that the caller filters with a truthiness check
  private createSensorObject3D(sensor: SensorParameterRowResponseDto): Object3D | void {
    // create the geom
    let geom = new SphereGeometry(0.3, 32, 16);
    let sensor3D = new Mesh(geom, new MeshLambertMaterial({ color: 0x02cb02 }));
    let sensorCoordinates;
    if (sensor.coordinates != null) {
      sensorCoordinates = sensor.coordinates;
    } else {
      return;
    }
    sensor3D.position.copy(sensorCoordinates);
    sensor3D.updateMatrixWorld();

    // set metadata
    sensor3D.userData = {
      id: sensor.sensorId,
      name: sensor.name,
      comment: sensor.comment,
      type: 'sensor',
    };
    return sensor3D;
  }

  private initCamera(instance: Instance, controls: MapControls, tileset: Tiles3D): void {
    const bbox = tileset.getBoundingBox();
    if (!bbox) {
      console.warn('Bounding box of tileset could not be computed');
      return;
    }

    const tmpVec3 = new Vector3();
    const ratio = bbox.getSize(tmpVec3).x / bbox.getSize(tmpVec3).z;

    const position = bbox
      .getCenter(new Vector3())
      .clone()
      .add(bbox.getSize(tmpVec3).multiply(new Vector3(-2, -2, ratio)));

    const lookAt = bbox.getCenter(tmpVec3);
    // the camera rotates around it, written by our tiler as the boreholes reach far below the floor
    const floorHeight = tileset.tiles.rootTileset?.extras?.['floorHeight'];
    lookAt.z = typeof floorHeight === 'number' ? floorHeight : bbox.min.z;

    this.placeCamera(instance, controls, position, lookAt);
  }

  private placeCamera(
    instance: Instance,
    controls: MapControls,
    position: Vector3,
    lookAt: Vector3,
  ) {
    instance.view.camera.position.set(position.x, position.y, position.z);
    instance.view.camera.lookAt(lookAt);
    controls.target.copy(lookAt);
    instance.notifyChange(instance.view.camera);
  }

  private showError(error: unknown): void {
    this.error.set(true);
    this.loading.set(false);
    console.error('3D View Error: ', error);
  }
}
