import assert from 'node:assert/strict';
import {compare, shadowChange} from './compare-native-lighting.mjs';

const pixels = (...values) => Buffer.from(values.flat());
const clear = [0, 0, 0, 0], white = [224, 224, 224, 255];
const grey = [112, 112, 112, 255];
const contact = [0, 0, 0, 128];
const glass = [38, 56, 68, 145];
const {ground, opaque, crop} = compare(
  pixels(grey, white, grey, glass, white, white),
  pixels(clear, contact, white, glass, clear, grey),
  pixels(contact, clear, grey, glass, clear, clear)
);
assert.equal(ground.pixels, 2);
assert.equal(opaque.pixels, 1);
assert.equal(crop.pixels, 6);
assert.deepEqual(opaque.sum, [112, 0]);
assert(Math.abs(ground.sum[0] - (112 + 224*128/255)) < 1e-6);
assert(Math.abs(ground.sum[1] - (224*128/255 - 112)) < 1e-6);
assert.equal(crop.sum[0], ground.sum[0] + 224);
assert.equal(crop.sum[1], ground.sum[1]);
assert.throws(() => compare(pixels(white), pixels(clear), pixels(clear, clear)));
// A constant offset cancels. A shadow moving the wrong way doubles the error.
const closed = [pixels(white, grey, grey), pixels(contact, clear, clear), pixels(clear, clear, clear)];
const opened = [pixels(grey, grey, white), pixels(clear, clear, clear), pixels(contact, contact, glass)];
assert.deepEqual(shadowChange(closed, opened),
  {pixels: 2, meanChange: [56, 56.22, 112.439], meanError: [112.22, 56.439]});
assert.throws(() => shadowChange(closed, opened.slice(1)));
assert.throws(() => shadowChange(closed, [pixels(grey), ...opened.slice(1)]));
const empty = [pixels(white), pixels(clear), pixels(clear)];
assert.throws(() => shadowChange(empty, empty), /No common ground/);
console.log('Native and Web frame comparison OK');
