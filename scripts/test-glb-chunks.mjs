import assert from 'node:assert/strict';
import { align4, parseGlb, buildGlb } from './glb-chunks.mjs';

for (let size = 0; size <= 32; ++size) {
  const json = { asset: { version: '2.0', generator: 'Ônibus ' + 'x'.repeat(size) } };
  const bin = Buffer.from(Array.from({ length: size }, (_, i) => i * 17));
  const output = buildGlb(json, bin);
  assert.equal(output.toString('ascii', 0, 4), 'glTF');
  assert.equal(output.readUInt32LE(4), 2);
  assert.equal(output.readUInt32LE(8), output.length);
  const jsonBytes = Buffer.from(JSON.stringify(json));
  assert.equal(output.readUInt32LE(12), Math.ceil(jsonBytes.length / 4) * 4);
  assert.equal(output.toString('ascii', 16, 20), 'JSON');
  const end = 20 + align4(jsonBytes.length);
  assert.ok(output.subarray(20 + jsonBytes.length, end).every(b => b === 32));
  assert.equal(output.readUInt32LE(end), Math.ceil(size / 4) * 4);
  assert.equal(output.toString('ascii', end + 4, end + 8), 'BIN\0');
  const decoded = parseGlb(output);
  assert.deepEqual(decoded.json, json);
  assert.deepEqual(decoded.binBuffer.subarray(0, size), bin);
  assert.ok(decoded.binBuffer.subarray(size).every(b => b === 0));
  assert.deepEqual(buildGlb(decoded.json, decoded.binBuffer), output);
  assert.throws(() => parseGlb(output.subarray(0, end)), /missing/);
}
assert.throws(() => parseGlb(Buffer.alloc(12)), /Not a GLB/);
