#!/usr/bin/env node
import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { basename, extname, join, resolve } from 'node:path';
import { parseArgs } from 'node:util';

import { Vector3 } from 'three';
import {
  tileIfcFile,
  TilingConfig,
  TilingProgressPhase,
} from '../app/features/visualization/tiling/ifc-tiler';

const DEFAULT_MAX_ELEMENTS_PER_TILE = 50;
const DEFAULT_MAX_DEPTH = 8;
const PHASE_LABELS: Record<TilingProgressPhase, string> = {
  parsing: 'Parsing IFC file...',
  triangulating: 'Triangulating geometry...',
  partitioning: 'Building spatial tiles...',
  writing: 'Writing glTF tiles...',
};

interface CliOptions {
  inputFile: string;
  outputDir: string;
  maxElementsPerTile: number;
  maxDepth: number;
  worldPosition: Vector3;
}

interface FileInfo {
  name: string;
  data: ArrayBuffer;
}

const USAGE = `Usage: ifc-tiler <input.ifc> <outputDir> [options]

Arguments:
  input.ifc                    Path to the input IFC file (must end with .ifc)
  outputDir                    Directory where the output will be written

Options:
  --maxElementsPerTile <n>     Max elements per tile (default: ${DEFAULT_MAX_ELEMENTS_PER_TILE})
  --maxDepth <n>               Max tree depth (default: ${DEFAULT_MAX_DEPTH})
  --worldPosition "[2, 4, 5]"  World position where to place this conversion, default to [0, 0, 0]
  -h, --help                   Show this help
`;

function fail(message: string): never {
  console.error(`Error: ${message}\n`);
  console.error(USAGE);
  process.exit(1);
}

function parsePositiveInt(name: string, raw: string | undefined, fallback: number): number {
  if (raw === undefined) return fallback;
  const value = Number(raw);
  if (!Number.isInteger(value) || value <= 0) {
    fail(`--${name} must be a positive integer (got '${raw}')`);
  }
  return value;
}

function parseWorldPosition(raw: string): Vector3 {
  if (raw === undefined) {
    throw new Error('Missing required option --world-position, e.g. "[1, 2, 3]"');
  }

  // Strip the surrounding brackets if present
  const match = raw.trim().match(/^\[(.*)\]$/);
  const inner = match ? match[1] : raw;

  const parts = inner.split(',').map((s) => Number.parseFloat(s.trim()));

  if (parts.length !== 3 || parts.some((p) => !Number.isFinite(p))) {
    throw new Error(`--world-position must contain exactly 3 finite floats, got "${raw}"`);
  }

  return new Vector3().fromArray(parts);
}

function parseCli(argv: string[]): CliOptions {
  let parsed;
  try {
    parsed = parseArgs({
      args: argv,
      allowPositionals: true,
      options: {
        maxElementsPerTile: { type: 'string', default: `${DEFAULT_MAX_ELEMENTS_PER_TILE}` },
        maxDepth: { type: 'string', default: `${DEFAULT_MAX_DEPTH}` },
        worldPosition: { type: 'string', default: '[0, 0, 0]' },
        help: { type: 'boolean', short: 'h' },
      },
    });
  } catch (e) {
    return fail((e as Error).message);
  }

  const { values, positionals } = parsed;

  if (values.help) {
    console.log(USAGE);
    process.exit(0);
  }

  if (positionals.length !== 2) {
    fail(`expected 2 positional arguments (inputFile, outputDir), got ${positionals.length}`);
  }

  const [inputArg, outputArg] = positionals;
  const inputFile = resolve(inputArg);
  const outputDir = resolve(outputArg);

  if (extname(inputFile).toLowerCase() !== '.ifc') {
    fail(`input file must end with .ifc (got '${basename(inputFile)}')`);
  }
  if (!existsSync(inputFile) || !statSync(inputFile).isFile()) {
    fail(`input file not found: ${inputFile}`);
  }
  if (existsSync(outputDir) && !statSync(outputDir).isDirectory()) {
    fail(`output path exists and is not a directory: ${outputDir}`);
  }

  return {
    inputFile,
    outputDir,
    maxElementsPerTile: parsePositiveInt(
      'maxElementsPerTile',
      values['maxElementsPerTile'],
      DEFAULT_MAX_ELEMENTS_PER_TILE,
    ),
    maxDepth: parsePositiveInt('maxDepth', values['maxDepth'], DEFAULT_MAX_DEPTH),
    worldPosition: parseWorldPosition(values['worldPosition']),
  };
}

function saveFiles(outputDir: string, files: FileInfo[]): void {
  for (const file of files) {
    // save file in the correct directory
    writeFileSync(join(outputDir, file.name), new Uint8Array(file.data));
  }
}

async function runTiling(ifcBytes: Uint8Array, config: TilingConfig): Promise<FileInfo[]> {
  const result = await tileIfcFile(
    ifcBytes,
    config,
    (phase: TilingProgressPhase) => {
      console.log(PHASE_LABELS[phase]);
    },
    'node_modules/web-ifc/',
  );
  const tilesetBytes = new TextEncoder().encode(JSON.stringify(result.tilesetJson, null, 2));
  const files: { name: string; data: ArrayBuffer }[] = [
    { name: 'tileset.json', data: tilesetBytes.buffer as ArrayBuffer },
  ];
  for (const [name, bytes] of result.tiles) {
    files.push({ name, data: bytes.buffer as ArrayBuffer });
  }
  return files;
}

function main(): void {
  const options = parseCli(process.argv.slice(2));

  mkdirSync(options.outputDir, { recursive: true });

  console.log('Input file         :', options.inputFile);
  console.log('Output directory   :', options.outputDir);
  console.log('maxElementsPerTile :', options.maxElementsPerTile);
  console.log('maxDepth           :', options.maxDepth);

  const ifcBytes: Uint8Array = readFileSync(options.inputFile);

  const config = {
    maxElementsPerTile: options.maxElementsPerTile,
    maxDepth: options.maxDepth,
    worldPosition: options.worldPosition,
  };

  runTiling(ifcBytes, config).then((files) => {
    console.log('Saving files...');
    saveFiles(options.outputDir, files);
  });
}

main();
