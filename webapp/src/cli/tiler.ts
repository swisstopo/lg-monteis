#!/usr/bin/env node
import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { basename, extname, join, resolve } from 'node:path';
import { parseArgs } from 'node:util';
import { Vector3 } from 'three';

// eslint-disable-next-line no-restricted-imports -- Node runs the tsc output without Angular path aliases.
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

interface CliOptions extends TilingConfig {
  inputFile: string;
  outputDir: string;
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
  // Strip the surrounding brackets if present
  const match = raw.trim().match(/^\[(.*)\]$/);
  const inner = match ? match[1] : raw;

  const parts = inner.split(',').map((s) => (s.trim() ? Number(s) : Number.NaN));

  if (parts.length !== 3 || parts.some((p) => !Number.isFinite(p))) {
    fail(`--worldPosition must be 3 numbers, got '${raw}'`);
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

async function main(): Promise<void> {
  const { inputFile, outputDir, ...config } = parseCli(process.argv.slice(2));

  console.log('Input file         :', inputFile);
  console.log('Output directory   :', outputDir);
  console.log('maxElementsPerTile :', config.maxElementsPerTile);
  console.log('maxDepth           :', config.maxDepth);

  const { files, skippedCount } = await tileIfcFile(
    readFileSync(inputFile),
    config,
    (phase) => console.log(PHASE_LABELS[phase]),
    'node_modules/web-ifc/',
  );

  console.log('Saving files...');
  mkdirSync(outputDir, { recursive: true });
  for (const { name, data } of files) {
    writeFileSync(join(outputDir, name), new Uint8Array(data));
  }
  console.log(`Wrote ${files.length} files, skipped ${skippedCount} element(s)`);
}

void main();
