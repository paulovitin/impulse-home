/**
 * Set HEV stock rim PBR to the tint used on the car (Appearance override):
 *   base color #121212, metallic 1.0, roughness 0.14
 *
 * JSON-only patch — BIN chunk copied through unchanged.
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildGlb, parseGlb } from './glb-chunks.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const TARGET = path.join(root, 'assets', 'wheels', 'HavalHEV-wheel.glb');
const RIM_BASE = [0x12 / 255, 0x12 / 255, 0x12 / 255, 1];

function patchJson(json) {
  let patched = 0;
  for (const mat of json.materials || []) {
    if (mat.name !== 'Rim Metal') continue;
    mat.pbrMetallicRoughness = {
      ...mat.pbrMetallicRoughness,
      baseColorFactor: RIM_BASE,
      metallicFactor: 1.0,
      roughnessFactor: 0.14,
    };
    patched++;
  }
  if (!patched) throw new Error('Rim Metal material not found');
  return patched;
}

const source = fs.readFileSync(TARGET);
const { json, binBuffer } = parseGlb(source);
const count = patchJson(json);
const output = buildGlb(json, binBuffer);
const tmp = `${TARGET}.tmp`;
fs.writeFileSync(tmp, output);
fs.renameSync(tmp, TARGET);
console.log(`patched ${path.relative(root, TARGET)}: ${count} Rim Metal slot(s) -> #121212 / metal 1.0 / rough 0.14`);
