import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {mkdirSync, mkdtempSync, readFileSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import sharp from 'sharp';

const script = fileURLToPath(new URL('./compare-native-body-frames.mjs', import.meta.url));
const root = mkdtempSync(join(tmpdir(), 'body-frames-'));
const before = join(root, 'before'), after = join(root, 'after');
const a = join(before, 'gt.png'), b = join(after, 'gt.png');

function run(status, ...flags) {
  const {stdout, stderr, status: actual} = spawnSync(process.execPath, [script, ...flags, before, after],
    {encoding: 'utf8'});
  assert.equal(actual, status, stderr || stdout);
  return status === 2 ? stderr : JSON.parse(stdout);
}

function write(file, pixels, width = 2) {
  const raw = {width, height: pixels.length / 4 / width, channels: 4};
  return sharp(Buffer.from(pixels), {raw}).png({compressionLevel: file === a ? 0 : 9}).toFile(file);
}

try {
  mkdirSync(before);
  mkdirSync(after);
  assert.match(run(2), /No PNG/);
  const clear = [0, 0, 0, 0], red = [255, 0, 0, 128];
  const pixels = [...clear, ...red, ...clear, ...clear];
  await write(a, pixels);
  await write(b, pixels);
  assert.notDeepEqual(readFileSync(a), readFileSync(b));
  assert.equal(run(0, '--strict').identical, true);
  await write(b, [42, ...pixels.slice(1)]);
  assert.deepEqual(run(1, '--strict').total,
    {visiblePixels: 1, rawDifferentPixels: 1, differentPixels: 0, maxError: 0, mae: 0});
  await write(b, [...clear, 0, 0, 0, 128, 0, 0, 0, 64, ...clear]);
  const result = run(0);
  assert.deepEqual(result.total,
    {visiblePixels: 2, rawDifferentPixels: 2, differentPixels: 2, maxError: 128, mae: 24});
  assert.deepEqual(result.frames['gt.png'].boxes, [
    {left: 1, top: 0, right: 1, bottom: 0}, {left: 0, top: 0, right: 1, bottom: 1}
  ]);
  assert.equal(run(1, '--strict').identical, false);
  await write(b, pixels, 1);
  assert.match(run(2), /Dimensions/);
  await write(b, Array(16).fill(0));
  assert.match(run(2), /transparent/);
  await write(join(after, 'hev.png'), pixels);
  assert.match(run(2), /names differ/);
  await write(join(before, 'hev.png'), pixels);
  await write(b, [...clear, ...clear, ...red, ...clear]);
  assert.equal(run(0).total.mae, 512 / 12);
} finally {
  rmSync(root, {recursive: true, force: true});
}
