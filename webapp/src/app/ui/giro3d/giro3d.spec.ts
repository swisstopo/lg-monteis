import { ComponentFixture, TestBed } from '@angular/core/testing';
import type Instance from '@giro3d/giro3d/core/Instance.js';
import type Tiles3D from '@giro3d/giro3d/entities/Tiles3D.js';
import { provideTranslateService } from '@ngx-translate/core';
import { Group, Mesh, MeshLambertMaterial, Vector3 } from 'three';
import type { MapControls } from 'three/examples/jsm/controls/MapControls.js';
import { afterEach, beforeEach, describe, expect, it, MockInstance, vi } from 'vitest';
import { Giro3d } from './giro3d';
import { TilesFetch } from './tiles-fetch-plugin';

const TILESET_URL = 'http://example.com/tileset';
const OTHER_TILESET_URL = 'http://example.com/other-tileset';
const TILE_URL = 'http://example.com/tile.glb';

// Empty dummy tileset
const TILESET = {
  asset: { version: '1.0' },
  geometricError: 100,
  root: {
    boundingVolume: { box: [0, 0, 0, 10, 0, 0, 0, 10, 0, 0, 0, 10] },
    geometricError: 0,
    refine: 'ADD',
    children: [],
  },
};

// `3d-tiles-renderer` is only a transitive dependency, so derive its types instead of importing it.
type TilesRenderer = Tiles3D['tiles'];
type FetchDataPlugin = { fetchData?: (url: string, options: RequestInit) => Promise<Response> };
type PluginDispatch = {
  invokeOnePlugin(fn: (plugin: FetchDataPlugin) => unknown): Promise<Response>;
};

/**
 * Requests a tile the way `TilesRendererBase` does: with a *shallow* copy of the single,
 * long-lived `fetchOptions` object it keeps per tileset, plus the tile's abort signal.
 */
const requestTileLikeTheRendererDoes = (
  tiles: TilesRenderer,
  url: string,
  signal: AbortSignal,
): Promise<Response> =>
  (tiles as unknown as PluginDispatch).invokeOnePlugin((plugin) =>
    plugin.fetchData?.(url, { ...tiles.fetchOptions, signal }),
  );

describe('Giro3d', () => {
  let component: Giro3d;
  let fixture: ComponentFixture<Giro3d>;
  let fetchTiles: ReturnType<typeof vi.fn<TilesFetch>>;

  const fetchedUrls = () => fetchTiles.mock.calls.map(([url]) => url);

  beforeEach(async () => {
    fetchTiles = vi.fn<TilesFetch>((url) => {
      if (url === TILESET_URL || url === OTHER_TILESET_URL) {
        return Promise.resolve(
          new Response(JSON.stringify(TILESET), {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
          }),
        );
      }
      if (url === TILE_URL) {
        return Promise.resolve(new Response(new ArrayBuffer(0), { status: 200 }));
      }
      return Promise.reject(new Error(`Not Found: ${url}`));
    });

    // Nothing may bypass the injected fetch function, so make a direct fetch fail loudly.
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.reject(new Error('unexpected direct fetch'))),
    );

    await TestBed.configureTestingModule({
      imports: [Giro3d],
      providers: [provideTranslateService()],
    }).compileComponents();

    fixture = TestBed.createComponent(Giro3d);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('tilesetUrl', TILESET_URL);
    fixture.componentRef.setInput('sensors', []);
    fixture.componentRef.setInput('fetch', fetchTiles);
    await fixture.whenStable();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('renders the giro3d canvas into the view container', () => {
    const view: HTMLDivElement = fixture.nativeElement.querySelector('.view');
    expect(view.querySelector('canvas')).toBeTruthy();
  });

  it('loads the tileset from the given URL', () => {
    expect(fetchedUrls()).toContain(TILESET_URL);
  });

  it('loads the new tileset when the URL changes', async () => {
    expect(fetchedUrls()).not.toContain(OTHER_TILESET_URL);

    fixture.componentRef.setInput('tilesetUrl', OTHER_TILESET_URL);
    await fixture.whenStable();

    expect(fetchedUrls()).toContain(OTHER_TILESET_URL);
  });

  it('walks from the clicked place, and Escape returns to the normal view', async () => {
    const giro3d = component as unknown as {
      instance: () => Instance;
      walkControls: { start: () => boolean; stop: () => void };
    };
    const { domElement } = giro3d.instance();
    const start = vi.spyOn(giro3d.walkControls, 'start').mockReturnValue(true);
    const stop = vi.spyOn(giro3d.walkControls, 'stop');
    const text = () => fixture.nativeElement.querySelector('.walk').textContent;
    const click = () => {
      domElement.dispatchEvent(new MouseEvent('mousedown'));
      domElement.dispatchEvent(new MouseEvent('mouseup'));
      return fixture.whenStable();
    };
    vi.spyOn(giro3d.instance(), 'pickObjectsAt').mockReturnValue([
      { object: new Mesh(), point: new Vector3() } as never,
    ]);

    await vi.waitFor(() => fixture.nativeElement.querySelector('.walk button').click());
    await fixture.whenStable();
    expect(text()).toContain('walk.choosing');
    await click();
    expect(start).toHaveBeenCalledOnce();
    expect(text()).toContain('walk.walking');

    domElement.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await fixture.whenStable();
    expect(stop).toHaveBeenCalled();
    expect(text()).toContain('walk.start');
  });

  describe('picking', () => {
    const part = (expressID: number) => {
      const mesh = new Mesh(undefined, new MeshLambertMaterial({ color: 0xffffff }));
      mesh.userData = { ifcProperties: { expressID } };
      return mesh;
    };
    let parts: ReturnType<typeof part>[];
    let instance: Instance;
    let pick: MockInstance<Instance['pickObjectsAt']>;

    const darkened = () => parts.map(({ material }) => material.color.r < 1);
    const mouse = (type: string, picked?: Mesh, buttons = 0) => {
      pick.mockReturnValue(picked ? [{ object: picked, point: new Vector3() } as never] : []);
      instance.domElement.dispatchEvent(new MouseEvent(type, { buttons }));
    };
    const hover = (picked?: Mesh) => {
      mouse('mousemove', picked);
      vi.advanceTimersByTime(100);
    };

    beforeEach(() => {
      parts = [part(1), part(1), part(2)];
      new Group().add(...parts);
      instance = (component as unknown as { instance: () => Instance }).instance();
      pick = vi.spyOn(instance, 'pickObjectsAt');
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    });

    afterEach(() => vi.useRealTimers());

    it('highlights and selects all parts of an element, not only the one under the mouse', () => {
      const [frame, pane] = parts;

      hover(pane);
      expect(darkened()).toEqual([true, true, false]);
      hover();
      expect(darkened()).toEqual([false, false, false]);

      // a click always comes after hovering, which must not reset the selection later on
      hover(pane);
      mouse('mousedown');
      mouse('mouseup', pane);
      expect(darkened()).toEqual([true, true, false]);
      // still the selected element
      hover(frame);
      hover();
      expect(darkened()).toEqual([true, true, false]);
    });

    it('searches the element under the mouse only once the mouse rests', () => {
      mouse('mousemove', parts[0]);
      mouse('mousemove', parts[0]);
      expect(pick).not.toHaveBeenCalled();

      vi.advanceTimersByTime(100);
      expect(pick).toHaveBeenCalledOnce();
    });

    it('does not search while the camera is dragged', () => {
      mouse('mousemove', parts[0]);
      mouse('mousemove', parts[0], 1);
      vi.advanceTimersByTime(100);

      expect(pick).not.toHaveBeenCalled();
    });

    it.each([
      ['the camera is dragged', 'mousemove', 1],
      ['the mouse leaves the viewer', 'mouseleave', 0],
    ])('removes the highlight but keeps the selection when %s', (_, type, buttons) => {
      const [wall, , door] = parts;
      hover(wall);
      mouse('mousedown');
      mouse('mouseup', wall);
      hover(door);
      expect(darkened()).toEqual([true, true, true]);

      mouse(type, door, buttons);
      expect(darkened()).toEqual([true, true, false]);
    });

    it('does not search anymore once the mouse has left the viewer', () => {
      mouse('mousemove', parts[0]);
      mouse('mouseleave');
      vi.advanceTimersByTime(100);

      expect(pick).not.toHaveBeenCalled();
    });

    it('does not search anymore once the viewer is closed', () => {
      mouse('mousemove', parts[0]);
      fixture.destroy();
      vi.advanceTimersByTime(100);

      expect(pick).not.toHaveBeenCalled();
    });
  });

  it.each([
    ['at the height of the gallery floors', { floorHeight: 512 }, 512],
    ['at the bottom of a model without a known floor', undefined, 440],
  ])('rotates the camera around the center, %s', async (_, extras, height) => {
    const box = [0, 0, 500, 100, 0, 0, 0, 200, 0, 0, 0, 60];
    const tileset = { ...TILESET, extras, root: { ...TILESET.root, boundingVolume: { box } } };
    fetchTiles.mockImplementation(() => Promise.resolve(new Response(JSON.stringify(tileset))));
    fixture.componentRef.setInput('tilesetUrl', OTHER_TILESET_URL);

    const { controls } = component as unknown as { controls: () => MapControls };
    await vi.waitFor(() => expect(controls().target.toArray()).toEqual([0, 0, height]));
  });

  const renderer = () => (component as unknown as { tileset: () => Tiles3D }).tileset().tiles;

  it('has room for all tiles of a whole lab model in view', () => {
    // the cache refuses further tiles once it is full, which leaves holes in the model
    expect(renderer().lruCache.maxBytesSize).toBeGreaterThan(1_000_000_000);
  });

  describe('tile requests', () => {
    it('routes them through the injected fetch function, never through `fetch` itself', async () => {
      const { signal } = new AbortController();

      await requestTileLikeTheRendererDoes(renderer(), TILE_URL, signal);

      expect(fetchedUrls()).toContain(TILE_URL);
      expect(fetch).not.toHaveBeenCalled();
    });

    it('forwards the abort signal so discarded tiles stop downloading', async () => {
      const { signal } = new AbortController();

      await requestTileLikeTheRendererDoes(renderer(), TILE_URL, signal);

      expect(fetchTiles).toHaveBeenLastCalledWith(TILE_URL, { signal });
    });

    it('picks up a replaced fetch function without rebuilding the tileset', async () => {
      const tileset = renderer();
      const replacement = vi.fn<TilesFetch>(() =>
        Promise.resolve(new Response(new ArrayBuffer(0), { status: 200 })),
      );
      fixture.componentRef.setInput('fetch', replacement);
      await fixture.whenStable();

      const { signal } = new AbortController();
      await requestTileLikeTheRendererDoes(renderer(), TILE_URL, signal);

      expect(renderer()).toBe(tileset);
      expect(replacement).toHaveBeenCalledWith(TILE_URL, { signal });
      expect(fetchedUrls()).not.toContain(TILE_URL);
    });
  });
});
