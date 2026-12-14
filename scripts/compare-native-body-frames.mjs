// Compare flat directories of 8-bit native PNG captures. Strict mode also
// checks hidden RGB under zero alpha, independently of PNG compression.
import assert from 'node:assert/strict';
import {readdirSync} from 'node:fs';
import {join} from 'node:path';
import {parseArgs} from 'node:util';
import sharp from 'sharp';

function names(dir) {
  const files = readdirSync(dir).filter(name => /\.png$/i.test(name)).sort();
  assert(files.length, 'No PNG frames in ' + dir);
  return files;
}

async function read(file) {
  const image = sharp(file, {ignoreIcc: true});
  const {format, depth, pages = 1} = await image.metadata();
  assert(format === 'png' && depth === 'uchar' && pages === 1, 'Expected an 8-bit PNG in ' + file);
  return image.ensureAlpha().raw().toBuffer({resolveWithObject: true});
}

function metrics() {
  return {visiblePixels: 0, rawDifferentPixels: 0, differentPixels: 0, maxError: 0, sum: 0};
}

function report({sum, maxError, ...counts}) {
  return {...counts, maxError: maxError / 255, mae: sum / (255 * 4 * counts.visiblePixels)};
}

function compare(before, after, name) {
  const {width, height} = before.info;
  assert(width === after.info.width && height === after.info.height, 'Dimensions differ for ' + name);
  const a = before.data, b = after.data, stats = metrics();
  const boxes = [null, null];
  for (let i = 0; i < a.length; i += 4) {
    const alpha = a[i+3], beta = b[i+3];
    if (alpha !== beta || a[i] !== b[i] || a[i+1] !== b[i+1] || a[i+2] !== b[i+2]) stats.rawDifferentPixels++;
    if (!alpha && !beta) continue;
    stats.visiblePixels++;
    const x = (i / 4) % width, y = Math.floor(i / 4 / width);
    for (let side = 0; side < 2; side++) {
      if (!(side ? beta : alpha)) continue;
      const box = boxes[side] ??= {left: x, top: y, right: x, bottom: y};
      box.left = Math.min(box.left, x);
      box.right = Math.max(box.right, x);
      box.bottom = y;
    }
    // Keep the numerator exact until reporting, including low-alpha edges.
    let peak = Math.abs(alpha - beta) * 255;
    stats.sum += peak;
    for (let c = 0; c < 3; c++) {
      const delta = Math.abs(a[i+c] * alpha - b[i+c] * beta);
      stats.sum += delta;
      peak = Math.max(peak, delta);
    }
    if (peak) stats.differentPixels++;
    stats.maxError = Math.max(stats.maxError, peak);
  }
  assert(boxes.every(Boolean), 'Fully transparent frame in ' + name);
  return {width, height, boxes, stats};
}

async function main() {
  const {positionals, values} = parseArgs({options: {strict: {type: 'boolean'}}, allowPositionals: true});
  assert(positionals.length === 2, 'Usage: node scripts/compare-native-body-frames.mjs [--strict] before after');
  const [before, after] = positionals;
  const files = names(before);
  assert.deepEqual(names(after), files, 'PNG names differ');
  const frames = {}, total = metrics();
  for (const name of files) {
    const {stats, ...frame} = compare(await read(join(before, name)), await read(join(after, name)), name);
    frames[name] = {...frame, ...report(stats)};
    for (const key of Object.keys(total)) {
      total[key] = key === 'maxError' ? Math.max(total[key], stats[key]) : total[key] + stats[key];
    }
  }
  const identical = total.rawDifferentPixels === 0;
  console.log(JSON.stringify({identical, total: report(total), frames}));
  if (values.strict && !identical) process.exitCode = 1;
}

main().catch(error => {
  console.error(error.message);
  process.exitCode = 2;
});
