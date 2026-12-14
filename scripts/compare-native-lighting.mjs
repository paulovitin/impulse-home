// Compare the same 1920 x 720 camera captures with and without a native change.
import assert from 'node:assert/strict';
import {writeFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import sharp from 'sharp';

const box = {left: 500, top: 68, width: 920, height: 558};
const keys = ['body', 'doors50', 'doors100', 'closed', 'folded', 'rear', 'hatch50',
  'hatch100', 'side', 'lowered', 'roof', 'curtain', 'vent', 'open'];
const bg = 224;

async function read(file) {
  const img = sharp(file);
  const {width, height} = await img.metadata();
  assert(width === 1920 && height === 720, 'Unexpected frame dimensions for ' + file);
  return img.extract(box).ensureAlpha().raw().toBuffer();
}

function error(pixels, web, i) {
  const alpha = pixels[i+3] / 255, ref = web[i+3] / 255;
  let sum = 0;
  for (let c = 0; c < 3; c++) sum += Math.abs((pixels[i+c] - bg)*alpha - (web[i+c] - bg)*ref);
  return sum / 3;
}

function region() {
  return {pixels: 0, sum: [0, 0]};
}

function add(region, count, prev, next) {
  region.pixels += count;
  region.sum[0] += prev;
  region.sum[1] += next;
}

function result(regions) {
  return Object.fromEntries(Object.entries(regions).map(([name, {pixels, sum}]) => {
    assert(pixels > 0, 'Empty comparison region ' + name);
    return [name, {pixels, mean: sum.map(value => Number((value / pixels).toFixed(3)))}];
  }));
}

function regions() {
  return {crop: region(), opaque: region(), ground: region()};
}

function possibleGround(pixels, i) {
  return pixels[i+3] < 250 && (!pixels[i+3] || pixels[i+1] <= 5);
}

function neutral(pixels, i) {
  return Math.abs(pixels[i] - pixels[i+2]) < 4;
}

function darkness(pixels, i) {
  return (bg - pixels[i+1]) * pixels[i+3] / 255;
}

// Isolate what changes with a door or hatch, cancelling any constant difference
// in the parked shadow. Use the same floor pixels in all six captures.
export function shadowChange(closed, opened) {
  const images = [...closed, ...opened];
  assert(closed.length === 3 && opened.length === 3 && images[0].length % 4 === 0);
  assert(images.every(image => image.length === images[0].length));
  const change = [0, 0, 0], residual = [0, 0], delta = [0, 0, 0];
  let pixels = 0;
  for (let i = 0; i < images[0].length; i += 4) {
    if (!neutral(closed[0], i) || !neutral(opened[0], i)
        || !possibleGround(closed[1], i) || !possibleGround(closed[2], i)
        || !possibleGround(opened[1], i) || !possibleGround(opened[2], i)) continue;
    if (Math.max(darkness(closed[0], i), darkness(opened[0], i),
      closed[1][i+3], closed[2][i+3], opened[1][i+3], opened[2][i+3]) < 8) continue;
    pixels++;
    for (let j = 0; j < 3; j++) {
      delta[j] = darkness(opened[j], i) - darkness(closed[j], i);
      change[j] += Math.abs(delta[j]);
      if (j) residual[j-1] += Math.abs(delta[j] - delta[0]);
    }
  }
  assert(pixels, 'No common ground for comparing the opening');
  const mean = value => Number((value / pixels).toFixed(3));
  return {pixels, meanChange: change.map(mean), meanError: residual.map(mean)};
}

export function compare(web, before, after) {
  assert(web.length > 0 && web.length % 4 === 0 && web.length === before.length && web.length === after.length);
  const data = regions();
  for (let i = 0; i < web.length; i += 4) {
    const a = error(before, web, i), b = error(after, web, i);
    // Always score the full crop, including changed silhouettes and transparent glass.
    add(data.crop, 1, a, b);
    const x = before[i+3], y = after[i+3];
    if (x >= 250 && y >= 250) add(data.opaque, 1, a, b);
    // Approximate shadow mask shared by both scores. Avoid opaque bodywork,
    // colored glass and empty backdrop. A shadow may exist on just one side.
    if ((x || y) && possibleGround(before, i) && possibleGround(after, i)
        && Math.max(x, y, bg - web[i+1]) >= 8 && neutral(web, i)) {
      add(data.ground, 1, a, b);
    }
  }
  return data;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const [web, previous, current, output] = process.argv.slice(2);
  assert(output, 'Expected Web, previous and current frame directories followed by output.json');
  const stats = {}, openings = {}, total = regions();
  for (const trim of ['phev34', 'hev', 'phev19', 'gt']) {
    stats[trim] = {};
    openings[trim] = {};
    let closed;
    for (const key of keys) {
      const file = trim + '-' + key + '.png';
      const frames = await Promise.all([web, previous, current].map(folder => read(resolve(folder, file))));
      assert.deepEqual([...frames[0].subarray(0, 4)], [bg, bg, bg, 255], 'Expected a flat gray background in ' + file);
      const data = compare(...frames);
      if (key === 'body' || key === 'rear') closed = frames;
      if (/^(doors|hatch)/.test(key)) openings[trim][key] = shadowChange(closed, frames);
      stats[trim][key] = result(data);
      for (const [name, {pixels, sum}] of Object.entries(data)) add(total[name], pixels, ...sum);
    }
  }
  writeFileSync(output, JSON.stringify({box, background: bg, total: result(total), stats, openings}, null, 2) + '\n');
}
