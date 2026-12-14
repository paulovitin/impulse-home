/**
 * Bake a few trunk-related material fixes into the HEV/PHEV body GLB so they
 * survive export without a Blender pass:
 *   - Plastic Black roughness 0 -> 0.5
 *   - Trunk Cover Matte.001 base color -> black
 *   - BuildingMesh-00023_1 / BuildingMesh-00024_1 -> Glass (Rear)
 *
 * IMPORTANT: patches JSON only and copies the BIN chunk through unchanged.
 * Do NOT round-trip through gltf-transform read/write — that rewrites vertex
 * layout and can disturb KTX2/Draco payloads. See docs/engineering "Editing GLB assets".
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { BIN_CHUNK, buildGlb, parseGlb } from './glb-chunks.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const TARGETS = [
  path.join(root, 'assets', '_source', 'haval-h6-hev.glb'),
  path.join(root, 'assets', 'haval-h6-hev-lite.glb'),
  path.join(root, 'assets', '_blender', 'haval-h6-hev-for-blender.glb'),
];

function patchJsonMaterials(json) {
  const materials = json.materials || [];
  const byName = (name) => materials.find((m) => m.name === name);

  const plasticBlack = byName('Plastic Black');
  if (plasticBlack?.pbrMetallicRoughness) {
    plasticBlack.pbrMetallicRoughness.roughnessFactor = 0.5;
  } else {
    throw new Error('Plastic Black material not found');
  }

  for (const paintName of ['Body', 'Roof']) {
    const paint = byName(paintName);
    if (paint?.pbrMetallicRoughness) {
      paint.pbrMetallicRoughness.metallicFactor = 0.63;
      paint.pbrMetallicRoughness.roughnessFactor = 0.38;
    }
  }

  let trunk001Index = materials.findIndex((m) => m.name === 'Trunk Cover Matte.001');
  if (trunk001Index < 0) {
    const trunkMatteIndexes = materials
      .map((m, i) => (m.name === 'Trunk Cover Matte' ? i : -1))
      .filter((i) => i >= 0);
    if (trunkMatteIndexes.length < 2) {
      throw new Error(`Expected 2 Trunk Cover Matte materials, found ${trunkMatteIndexes.length}`);
    }
    // Blender names the second clone "Trunk Cover Matte.001" — on this model that
    // slot is the fixed cargo-floor cover (BuildingMesh-00101), which appears as
    // the first Trunk Cover Matte entry in the exported materials array.
    trunk001Index = trunkMatteIndexes[0];
    materials[trunk001Index].name = 'Trunk Cover Matte.001';
  }
  materials[trunk001Index].pbrMetallicRoughness.baseColorFactor = [0, 0, 0, 1];

  const glassRearIndex = materials.findIndex((m) => m.name === 'Glass (Rear)');
  if (glassRearIndex < 0) throw new Error('Glass (Rear) material not found');

  for (const node of json.nodes || []) {
    if (node.name !== 'BuildingMesh-00023_1' && node.name !== 'BuildingMesh-00024_1') continue;
    const mesh = json.meshes?.[node.mesh];
    if (!mesh) continue;
    for (const prim of mesh.primitives || []) {
      prim.material = glassRearIndex;
    }
  }

  return {
    plasticBlackRoughness: plasticBlack.pbrMetallicRoughness.roughnessFactor,
    trunk001Index,
    glassRearIndex,
  };
}

function patchJsonGlb(file) {
  const source = fs.readFileSync(file);
  const { json, binBuffer } = parseGlb(source);
  const report = patchJsonMaterials(json);
  const output = buildGlb(json, binBuffer);
  const tmp = `${file}.tmp`;
  fs.writeFileSync(tmp, output);
  fs.renameSync(tmp, file);
  return { ...report, binUnchanged: extractBin(source).equals(binBuffer) };
}

function extractBin(buf) {
  let off = 12;
  while (off + 8 <= buf.length) {
    const len = buf.readUInt32LE(off);
    const type = buf.readUInt32LE(off + 4);
    if (type === BIN_CHUNK) return buf.subarray(off + 8, off + 8 + len);
    off += 8 + len;
  }
  throw new Error('BIN chunk missing');
}

for (const file of TARGETS) {
  if (!fs.existsSync(file)) {
    console.log(`skip: ${file} (missing)`);
    continue;
  }
  const report = patchJsonGlb(file);
  console.log(`patched ${path.relative(root, file)}:`, JSON.stringify(report));
}
