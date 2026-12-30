import Tiles3D from '@giro3d/giro3d/entities/Tiles3D.js';
import {
  Box3,
  Mesh,
  MeshStandardMaterial,
  Object3D,
  PerspectiveCamera,
  Raycaster,
  Vector3,
} from 'three';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
import { IfcAPI } from 'web-ifc';
import { extractElements } from './ifc-extractor';
import { tileIfcFile, TilingConfig } from './ifc-tiler';

const CONFIG: TilingConfig = { maxElementsPerTile: 50, maxDepth: 8 };

// A 2 x 4 x 6 m box
const BOX = 'IFCEXTRUDEDAREASOLID(#20,#11,#12,6.)';
const BROKEN = 'IFCSPHERE($,$)';

/** A window made of an opaque grey and a transparent blue solid, with a hole and a wall. */
function ifcFile({
  at = '10.,20.,30.',
  wallAt = at,
  solids = [BOX, BOX],
  extra = '',
}: { at?: string; wallAt?: string; solids?: string[]; extra?: string } = {}): Uint8Array {
  return new TextEncoder().encode(`ISO-10303-21;
HEADER;
FILE_DESCRIPTION((''),'2;1');
FILE_NAME('','',(''),(''),'','','');
FILE_SCHEMA(('IFC4'));
ENDSEC;
DATA;
#1=IFCSIUNIT(*,.LENGTHUNIT.,$,.METRE.);
#2=IFCUNITASSIGNMENT((#1));
#3=IFCGEOMETRICREPRESENTATIONCONTEXT($,'Model',3,1.E-05,#11,$);
#4=IFCPROJECT('0000000000000000000001',$,'Lab',$,$,$,$,(#3),#2);
#10=IFCCARTESIANPOINT((0.,0.,0.));
#11=IFCAXIS2PLACEMENT3D(#10,$,$);
#12=IFCDIRECTION((0.,0.,1.));
#13=IFCCARTESIANPOINT((0.,0.));
#14=IFCAXIS2PLACEMENT2D(#13,$);
#20=IFCRECTANGLEPROFILEDEF(.AREA.,$,#14,2.,4.);
#30=${solids[0]};
#31=${solids[1]};
#40=IFCCOLOURRGB($,0.5,0.5,0.5);
#41=IFCSURFACESTYLERENDERING(#40,0.,$,$,$,$,$,$,.FLAT.);
#42=IFCSURFACESTYLE('grey',.BOTH.,(#41));
#43=IFCSTYLEDITEM(#30,(#42),$);
#50=IFCCOLOURRGB($,0.,0.,1.);
#51=IFCSURFACESTYLERENDERING(#50,0.75,$,$,$,$,$,$,.FLAT.);
#52=IFCSURFACESTYLE('blue',.BOTH.,(#51));
#53=IFCSTYLEDITEM(#31,(#52),$);
#60=IFCSHAPEREPRESENTATION(#3,'Body','SweptSolid',(#30,#31));
#61=IFCPRODUCTDEFINITIONSHAPE($,$,(#60));
#62=IFCCARTESIANPOINT((${at}));
#63=IFCAXIS2PLACEMENT3D(#62,$,$);
#64=IFCLOCALPLACEMENT($,#63);
#65=IFCWINDOW('0000000000000000000002',$,'North window',$,$,#64,#61,$,$,$,$,$,$);
#70=IFCEXTRUDEDAREASOLID(#20,#11,#12,6.);
#71=IFCSHAPEREPRESENTATION(#3,'Body','SweptSolid',(#70));
#72=IFCPRODUCTDEFINITIONSHAPE($,$,(#71));
#73=IFCOPENINGELEMENT('0000000000000000000003',$,'Hole',$,$,#64,#72,$,.OPENING.);
#80=IFCSHAPEREPRESENTATION(#3,'Body','SweptSolid',(#70));
#81=IFCPRODUCTDEFINITIONSHAPE($,$,(#80));
#82=IFCCARTESIANPOINT((${wallAt}));
#83=IFCAXIS2PLACEMENT3D(#82,$,$);
#84=IFCLOCALPLACEMENT($,#83);
#85=IFCWALL('0000000000000000000004',$,'Wall',$,$,#84,#81,$,$);
${extra}
ENDSEC;
END-ISO-10303-21;`);
}

async function tile(ifc: Uint8Array, config = CONFIG) {
  const { files, skippedCount } = await tileIfcFile(
    ifc,
    config,
    undefined,
    '/node_modules/web-ifc/',
  );
  const root = JSON.parse(new TextDecoder().decode(files[0].data)).root;
  const box: number[] = root.boundingVolume.box;
  const center = new Vector3().fromArray(box).add(new Vector3().fromArray(root.transform, 12));
  return { files, skippedCount, root, box, center };
}

async function meshesOf(glb: ArrayBuffer): Promise<Mesh[]> {
  const meshes: Mesh[] = [];
  const { scene } = await new GLTFLoader().parseAsync(glb, '');
  scene.traverse((object: Object3D) => {
    if (object instanceof Mesh) meshes.push(object);
  });
  return meshes;
}

// the path the viewer reads
const nameOf = (mesh: Mesh) => mesh.userData['ifcProperties'].Name.value;

describe('tileIfcFile', () => {
  it('writes a tileset the viewer can load, with the metadata and colors of the elements', async () => {
    const { files, skippedCount } = await tile(ifcFile());

    expect(files.map((file) => file.name)).toEqual(['tileset.json', 'tile_0.glb']);
    expect(skippedCount).toBe(0);

    const meshes = await meshesOf(files[1].data);
    expect(meshes.map((mesh) => nameOf(mesh)).sort()).toEqual([
      'North window',
      'North window',
      'Wall',
    ]);

    const [frame, pane] = meshes.filter((mesh) => nameOf(mesh) === 'North window');
    expect(frame.userData).toMatchObject({
      ifcType: 'IfcWindow',
      ifcProperties: { GlobalId: { value: '0000000000000000000002' } },
    });
    const frameMaterial = frame.material as MeshStandardMaterial;
    const paneMaterial = pane.material as MeshStandardMaterial;
    expect(frameMaterial.transparent).toBe(false);
    expect(frameMaterial.color.r).toBeCloseTo(0.5);
    expect(paneMaterial.transparent).toBe(true);
    expect(paneMaterial.opacity).toBeCloseTo(0.25);
    expect(paneMaterial.color.b).toBeCloseTo(1);
  });

  /** A wall per operator, all showing the same 2 x 4 x 6 m box. */
  const mappedWalls = (...operators: string[]) =>
    ['#100=IFCREPRESENTATIONMAP(#11,#80);', ...operators.map(mappedWall)].join('\n');
  const mappedWall = (operator: string, i: number) => {
    const id = 110 + i * 10;
    return `#${id}=${operator};
#${id + 1}=IFCMAPPEDITEM(#100,#${id});
#${id + 2}=IFCSHAPEREPRESENTATION(#3,'Body','MappedRepresentation',(#${id + 1}));
#${id + 3}=IFCPRODUCTDEFINITIONSHAPE($,$,(#${id + 2}));
#${id + 4}=IFCWALL('00000000000000000001${id}',$,'Mapped ${i}',$,$,#64,#${id + 3},$,$);`;
  };
  const trianglesOf = (mesh: Mesh) => mesh.geometry.index!.count / 3;
  const sizeOf = (mesh: Mesh) => new Box3().setFromObject(mesh, true).getSize(new Vector3());

  it('stores a repeated shape once, each use keeping its own place, material and metadata', async () => {
    const same = 'IFCCARTESIANTRANSFORMATIONOPERATOR3D($,$,#10,1.,$)';
    const moved = 'IFCCARTESIANTRANSFORMATIONOPERATOR3D($,$,#62,1.,$)';
    const { files } = await tile(ifcFile({ extra: mappedWalls(same, moved) }));

    const meshes = await meshesOf(files[1].data);
    const [a, b] = ['Mapped 0', 'Mapped 1'].map((name) =>
      meshes.find((mesh) => nameOf(mesh) === name)!,
    );
    expect(a.geometry).toBe(b.geometry);
    expect(a.material).not.toBe(b.material);
    // moved by 10, 20, 30 in the Z-up axes of IFC
    expect(b.position.clone().sub(a.position).toArray()).toEqual([10, 30, -20]);
  });

  it('does not mix up a cut shape with the uncut one', async () => {
    const same = 'IFCCARTESIANTRANSFORMATIONOPERATOR3D($,$,#10,1.,$)';
    const cut = `#200=IFCRECTANGLEPROFILEDEF(.AREA.,$,#14,5.,1.);
#201=IFCEXTRUDEDAREASOLID(#200,#11,#12,3.);
#202=IFCSHAPEREPRESENTATION(#3,'Body','SweptSolid',(#201));
#203=IFCPRODUCTDEFINITIONSHAPE($,$,(#202));
#204=IFCOPENINGELEMENT('0000000000000000000204',$,'Hole',$,$,#64,#203,$,.OPENING.);
#205=IFCRELVOIDSELEMENT('0000000000000000000205',$,$,$,#124,#204);`;
    const extra = `${mappedWalls(same, same, same)}\n${cut}`;
    const { files } = await tile(ifcFile({ extra }));

    const triangles = Object.fromEntries(
      (await meshesOf(files[1].data)).map((mesh) => [nameOf(mesh), trianglesOf(mesh)]),
    );
    expect(triangles['Mapped 0']).toBe(12);
    expect(triangles['Mapped 1']).toBeGreaterThan(12);
    expect(triangles['Mapped 2']).toBe(12);
  });

  it('keeps the shape of a skewed part, which a glTF node cannot express', async () => {
    // axes at 45 degrees to the box, stretched 3 times along the first one
    const skewed = `IFCCARTESIANTRANSFORMATIONOPERATOR3DNONUNIFORM($,$,#10,3.,$,1.,1.)`;
    const extra = mappedWalls(skewed).replace(
      '#100=IFCREPRESENTATIONMAP(#11,#80);',
      `#90=IFCDIRECTION((1.,1.,0.));
#91=IFCAXIS2PLACEMENT3D(#10,#12,#90);
#100=IFCREPRESENTATIONMAP(#91,#80);`,
    );
    const { files } = await tile(ifcFile({ extra }));

    const wall = (await meshesOf(files[1].data)).find((m) => nameOf(m) === 'Mapped 0')!;
    // corners at (+-1, +-2), turned by 45 degrees: 3 / sqrt(2) from the center on both axes
    const size = sizeOf(wall);
    expect(size.x).toBeCloseTo(3 * 3 * Math.SQRT2, 4);
    expect(size.y).toBeCloseTo(6, 4);
    expect(size.z).toBeCloseTo(3 * Math.SQRT2, 4);
  });

  it.each([
    ['mirrored', 'IFCCARTESIANTRANSFORMATIONOPERATOR3D(#90,$,#10,$,$)'],
    ['mirrored and scaled', 'IFCCARTESIANTRANSFORMATIONOPERATOR3DNONUNIFORM(#90,$,#10,3.,$,2.,1.)'],
    ['mirrored and skewed', 'IFCCARTESIANTRANSFORMATIONOPERATOR3D(#90,#91,#10,$,$)'],
  ])('keeps the outside of a %s part outside', async (_, operator) => {
    const directions = '#90=IFCDIRECTION((-1.,0.,0.));\n#91=IFCDIRECTION((0.3,1.,0.));';
    const { files } = await tile(ifcFile({ extra: `${directions}\n${mappedWalls(operator)}` }));

    const wall = (await meshesOf(files[1].data)).find((m) => nameOf(m) === 'Mapped 0')!;
    wall.updateMatrixWorld(true);
    const top = new Box3().setFromObject(wall).getCenter(new Vector3());
    top.y += 3;
    // from 1 m above, slightly off the edge between the two triangles of the top
    const from = top.clone().add(new Vector3(0.1, 1, 0));
    const [hit] = new Raycaster(from, new Vector3(0, -1, 0)).intersectObject(wall);

    // a wrongly oriented top is looked through, down to the bottom at 7 m
    expect(hit.distance).toBeCloseTo(1, 4);
    const normal = new Vector3().fromBufferAttribute(
      wall.geometry.getAttribute('normal'),
      hit.face!.a,
    );
    expect(normal.dot(hit.face!.normal)).toBeCloseTo(1, 4);
  });

  it('writes one file per leaf, below a tile with the size of its largest element', async () => {
    // a window of 7.5 m, and a wall that is twice as large
    const large = mappedWalls('IFCCARTESIANTRANSFORMATIONOPERATOR3D($,$,#10,2.,$)');
    const { files, root } = await tile(ifcFile({ extra: large }));

    expect(files.map((file) => file.name)).toEqual(['tileset.json', 'tile_0.glb', 'tile_1.glb']);
    const [group, otherGroup] = root.children;
    const size = Math.hypot(2, 4, 6);
    expect(root.geometricError).toBeCloseTo(2 * size, 4);
    expect(group.geometricError).toBeCloseTo(2 * size, 4);
    expect(otherGroup.geometricError).toBeCloseTo(size, 4);
    // the viewer would always load a content in the group itself
    expect(group.content).toBeUndefined();
    expect(group.children).toEqual([
      expect.objectContaining({ geometricError: 0, content: { uri: 'tile_0.glb' } }),
    ]);
    expect(otherGroup.children[0].content).toEqual({ uri: 'tile_1.glb' });
  });

  describe('loaded by the viewer', () => {
    /** Loads the tiles like the viewer. `updateUntil` moves the camera and waits for a file. */
    function load({ files, center }: Awaited<ReturnType<typeof tile>>, height: number) {
      const requested: string[] = [];
      const { tiles } = new Tiles3D({ url: 'http://x/tileset.json', errorTarget: 12 });
      tiles.registerPlugin({
        priority: -Infinity,
        fetchData: (url: string) => {
          const name = url.split('/').at(-1)!;
          requested.push(name);
          return Promise.resolve(new Response(files.find((file) => file.name === name)!.data));
        },
      });
      const camera = new PerspectiveCamera(30, 16 / 9, 0.1, 100_000);
      camera.up.set(0, 0, 1);
      tiles.setCamera(camera);
      tiles.setResolution(camera, (height * 16) / 9, height);
      onTestFinished(() => tiles.dispose());

      const updateUntil = async (offset: Vector3, name: string) => {
        camera.position.copy(center).add(offset);
        camera.lookAt(center);
        camera.updateMatrixWorld();
        await vi.waitFor(() => {
          tiles.update();
          expect(requested).toContain(name);
        });
      };
      return { requested, updateUntil };
    }

    it('shows the largest elements from the start, even if they are tiny', async () => {
      // two elements of 7.5 m, 1 km apart
      const tileset = await tile(ifcFile({ wallAt: '1010.,20.,30.' }));
      const { box } = tileset;
      const size = new Vector3(box[3], box[7], box[11]).multiplyScalar(2);
      const start = size.clone().multiply(new Vector3(-2, -2, size.x / size.z));

      // in a small window, where everything has fewer pixels
      await load(tileset, 360).updateUntil(start, 'tile_0.glb');
    });

    it('shows small elements only when they are close', async () => {
      // a wall of 15 m, and a window of 7.5 m
      const large = mappedWalls('IFCCARTESIANTRANSFORMATIONOPERATOR3D($,$,#10,2.,$)');
      const { requested, updateUntil } = load(await tile(ifcFile({ extra: large })), 1080);

      await updateUntil(new Vector3(0, -2000, 0), 'tile_0.glb');
      expect(requested).toEqual(['tileset.json', 'tile_0.glb']);

      await updateUntil(new Vector3(0, -200, 0), 'tile_1.glb');
    });
  });

  it('describes the bounds in the Z-up axes of 3D Tiles', async () => {
    const { box, center } = await tile(ifcFile());

    expect(center.toArray()).toEqual([10, 20, 33]);
    expect([box[3], box[7], box[11]]).toEqual([1, 2, 3]);
  });

  it('moves a model with local coordinates to the world position', async () => {
    const worldPosition = { x: 2_579_370, y: 1_247_646, z: 520 };
    const { center } = await tile(ifcFile(), { ...CONFIG, worldPosition });

    expect(center.toArray()).toEqual([2_579_380, 1_247_666, 553]);
  });

  it('keeps the position and precision of a model in LV95', async () => {
    const worldPosition = { x: 2_579_370, y: 1_247_646, z: 520 };
    const { box, center } = await tile(ifcFile({ at: '2579380.123,1247666.,500.' }), {
      ...CONFIG,
      worldPosition,
    });

    expect(center.x).toBeCloseTo(2_579_380.123, 4);
    expect(center.y).toBeCloseTo(1_247_666, 4);
    expect(box[3]).toBeCloseTo(1, 4);
  });

  it('recognizes a model in LV95 that uses millimetres', async () => {
    const solid = 'IFCEXTRUDEDAREASOLID(#20,#11,#12,6000.)';
    const ifc = ifcFile({ at: '2579380000.,1247656000.,530000.', solids: [solid, solid] });
    const inMillimetres = new TextDecoder()
      .decode(ifc)
      .replace('.LENGTHUNIT.,$,', '.LENGTHUNIT.,.MILLI.,');
    const worldPosition = { x: 2_579_370, y: 1_247_646, z: 520 };
    const { center } = await tile(new TextEncoder().encode(inMillimetres), {
      ...CONFIG,
      worldPosition,
    });

    expect(center.x).toBeCloseTo(2_579_380, 3);
    expect(center.y).toBeCloseTo(1_247_656, 3);
    expect(center.z).toBeCloseTo(533, 3);
  });

  it('stores the typical height of the gallery floors, for the camera of the viewer', async () => {
    const gallery = (id: number, z: number) => `#${id}=IFCCARTESIANPOINT((10.,20.,${z}.));
#${id + 1}=IFCAXIS2PLACEMENT3D(#${id},$,$);
#${id + 2}=IFCLOCALPLACEMENT($,#${id + 1});
#${id + 3}=IFCVIRTUALELEMENT('00000000000000000001${id}',$,'Gallery',$,$,#${id + 2},#81,$);`;
    const floorHeight = async (extra?: string) => {
      const worldPosition = { x: 2_579_370, y: 1_247_646, z: 520 };
      const { files } = await tile(ifcFile({ extra }), { ...CONFIG, worldPosition });
      return JSON.parse(new TextDecoder().decode(files[0].data)).extras.floorHeight;
    };

    const galleries = [gallery(100, 5), gallery(110, -40), gallery(120, 2)].join('\n');
    expect(await floorHeight(galleries)).toBeCloseTo(522, 3);
    expect(await floorHeight()).toBeUndefined();
  });

  it('counts the elements that web-ifc could not triangulate, but not the openings', async () => {
    const { skippedCount } = await tile(ifcFile({ solids: [BROKEN, BROKEN] }));

    expect(skippedCount).toBe(1);
  });

  it('counts an unreadable element, and still converts the others', async () => {
    const { files, skippedCount } = await tile(ifcFile({ extra: '#99=IFCWALL();' }));

    expect(skippedCount).toBe(1);
    expect((await meshesOf(files[1].data)).map(nameOf)).toContain('Wall');
  });

  it('gets copies from web-ifc, as its memory is reused for the next geometry', async () => {
    const api = new IfcAPI();
    api.SetWasmPath('/node_modules/web-ifc/', true);
    await api.Init(undefined, true);
    const { elements } = extractElements(api, api.OpenModel(ifcFile()));
    api.Dispose();

    const { vertices, indices } = elements[0].parts[0].geometry;
    // a view would have the whole WASM memory as its buffer
    expect(vertices.buffer.byteLength).toBe(vertices.byteLength);
    expect(indices.buffer.byteLength).toBe(indices.byteLength);
  });

  it('fails on a file without any elements', async () => {
    const noElements = new TextDecoder().decode(ifcFile()).replace(/#(65|85)=.*\n/g, '');

    await expect(tile(new TextEncoder().encode(noElements))).rejects.toThrow(/No triangulated/);
  });
});
