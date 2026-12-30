#!/usr/bin/env node
import { createHash, randomUUID } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { fileURLToPath } from 'node:url';

const manifest = '.cc-bot-source-manifest.json';
const localFiles = new Set(['maps.json', 'map.yml', 'compose.override.yml', 'compose.override.yaml']);
const excluded = new Set(['.git', 'node_modules', 'reports', 'release.json', '.env', ...localFiles]);
const protectedName = name => excluded.has(name) || name.startsWith(manifest)
  || (name.startsWith('.env.') && name !== '.env.example');
const stat = file => fs.lstatSync(file, { throwIfNoEntry: false });
const digest = file => createHash('sha256').update(fs.readFileSync(file)).digest('hex');

function fail(message) {
  throw new Error(message);
}

function scan(dir, files = new Map(), prefix = '') {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (protectedName(entry.name)) continue;
    const file = path.join(dir, entry.name);
    const relative = prefix + entry.name;
    if (entry.isDirectory()) scan(file, files, relative + '/');
    else if (entry.isFile()) files.set(relative, digest(file));
    else fail('Unsupported source entry: ' + relative);
  }
  return files;
}

// Validate even stale manifest entries before considering a deletion.
function destination(root, relative) {
  let file = root;
  for (const part of relative.split('/')) {
    if (!part || part === '.' || part === '..' || protectedName(part)) fail('Unsafe manifest path');
    file = path.join(file, part);
    if (stat(file)?.isSymbolicLink()) fail('Destination contains a symlink: ' + relative);
  }
  return file;
}

function replace(file, data, mode) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const temp = file + '.' + randomUUID();
  try {
    fs.writeFileSync(temp, data, { flag: 'wx', mode });
    fs.chmodSync(temp, mode);
    fs.renameSync(temp, file);
  } finally {
    fs.rmSync(temp, { force: true });
  }
}

function sync(source, production, check, adopt) {
  const src = fs.realpathSync(source);
  if (!stat(production)?.isDirectory()) fail('Expected an existing production directory');
  const dest = fs.realpathSync(production);
  if (src === dest || src.startsWith(dest + '/') || dest.startsWith(src + '/')) fail('Overlapping directories');
  const file = path.join(dest, manifest);
  const info = stat(file);
  if (info && !info.isFile()) fail('Invalid manifest file');
  const previous = info ? JSON.parse(fs.readFileSync(file, 'utf8')) : { version: 1, files: {} };
  if (previous?.version !== 1 || !previous.files || typeof previous.files !== 'object'
      || Array.isArray(previous.files)) fail('Invalid manifest format');

  const before = new Map(Object.entries(previous.files));
  // Stop tracking local configuration from older manifests without deleting it.
  for (const name of localFiles) before.delete(name);
  const next = scan(src);
  if (!next.size) fail('Empty source directory');
  const writes = [], deletes = [];
  for (const relative of new Set([...before.keys(), ...next.keys()])) {
    const target = destination(dest, relative);
    const existing = stat(target);
    if (existing && !existing.isFile()) fail('Expected regular file: ' + relative);
    const current = existing && digest(target);
    const wanted = next.get(relative);
    if (current === wanted) continue;
    if (current !== before.get(relative) && !(adopt && !info)) {
      fail('Source sync conflict: ' + relative);
    }
    if (wanted) writes.push(relative);
    else deletes.push(target);
  }
  console.log(`Bot source${check ? ' check' : ''}: ${writes.length} writes, ${deletes.length} removals${adopt && !info ? ' (adopt)' : ''}`);
  if (check) return;
  for (const relative of writes) {
    const input = path.join(src, relative);
    replace(path.join(dest, relative), fs.readFileSync(input), fs.statSync(input).mode & 0o777);
  }
  for (const target of deletes) fs.unlinkSync(target);
  replace(file, JSON.stringify({ version: 1, files: Object.fromEntries(next) }, null, 2) + '\n', 0o600);
}

try {
  const { values, positionals } = parseArgs({ allowPositionals: true, options: {
    source: { type: 'string' }, production: { type: 'string' },
    check: { type: 'boolean' }, adopt: { type: 'boolean' },
  } });
  const source = values.source || positionals[0] || fileURLToPath(new URL('../harness/protocol-client', import.meta.url));
  const production = values.production || positionals[1] || process.env.CC_BOT_PRODUCTION_DIR;
  if (!production || positionals.length > 2) fail('Use --source DIR --production DIR [--check] [--adopt]');
  sync(source, production, values.check, values.adopt);
} catch (error) {
  console.error(error instanceof SyntaxError ? 'Invalid source manifest JSON' : error.message);
  process.exitCode = 1;
}
