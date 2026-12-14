// Expand the boot model into uncompressed float32 geometry offline.
import { NodeIO, VertexLayout } from '@gltf-transform/core';
import { ALL_EXTENSIONS } from '@gltf-transform/extensions';
import draco3d from 'draco3dgltf';
import { MeshoptDecoder, MeshoptEncoder } from 'meshoptimizer';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const assetsDir = path.join(root, 'assets');
const backupDir = path.join(assetsDir, '_backup', 'pre-decompress');

const TARGETS = [
  'haval-h6-hev-lite.glb',
];

const COMPRESSION_EXTENSIONS = [
  'KHR_draco_mesh_compression',
  'EXT_meshopt_compression',
];

const io = new NodeIO()
  // CRITICAL: write tightly-packed, non-interleaved attributes.
  //
  // gltf-transform defaults to VertexLayout.INTERLEAVED, which packs POSITION /
  // NORMAL / TEXCOORD into one bufferView with a byteStride (24 or 32 bytes
  // here). That is valid glTF and three.js loads it happily as
  // InterleavedBufferAttribute — but the viewer edits vertex data on the CPU
  // (_deformTireBore, computeVertexNormals, `position.needsUpdate = true`) with
  // code that assumes a packed array, so those writes land in the wrong slots
  // and corrupt neighbouring attributes. On the car this rendered the whole
  // model as vertical smears.
  //
  // Draco decoding produces separate packed arrays, which is why the compressed
  // build never hit this. SEPARATE reproduces that layout exactly.
  .setVertexLayout(VertexLayout.SEPARATE)
  .registerExtensions(ALL_EXTENSIONS)
  .registerDependencies({
    'draco3d.decoder': await draco3d.createDecoderModule(),
    'draco3d.encoder': await draco3d.createEncoderModule(),
    'meshopt.decoder': MeshoptDecoder,
    'meshopt.encoder': MeshoptEncoder,
  });

/** Read the glTF JSON chunk out of a .glb without a full parse. */
function glbExtensions(file) {
  const buf = fs.readFileSync(file);
  if (buf.length < 12 || buf.readUInt32LE(0) !== 0x46546c67) return null;
  let off = 12;
  while (off + 8 <= buf.length) {
    const len = buf.readUInt32LE(off);
    const type = buf.readUInt32LE(off + 4);
    if (type === 0x4e4f534a) {
      return JSON.parse(buf.slice(off + 8, off + 8 + len).toString('utf8')).extensionsUsed || [];
    }
    off += 8 + len;
  }
  return [];
}

let converted = 0, skipped = 0, before = 0, after = 0;

for (const rel of TARGETS) {
  const file = path.join(assetsDir, rel);
  if (!fs.existsSync(file)) { console.log(`  MISS  ${rel} (not found)`); skipped++; continue; }

  const exts = glbExtensions(file);
  if (exts === null) { console.log(`  skip  ${rel} (not a GLB)`); skipped++; continue; }

  const compressed = exts.filter((e) => COMPRESSION_EXTENSIONS.includes(e));
  if (compressed.length === 0) {
    console.log(`  skip  ${rel} (already uncompressed)`);
    skipped++;
    continue;
  }

  const sizeBefore = fs.statSync(file).size;
  const doc = await io.read(file);

  // io.read() has already decoded the compressed accessors into memory, so
  // dropping the extension object simply stops it being re-encoded on write and
  // clears it from extensionsUsed/extensionsRequired. Geometry is unchanged:
  // no requantization, no attribute-type change.
  for (const ext of doc.getRoot().listExtensionsUsed()) {
    if (COMPRESSION_EXTENSIONS.includes(ext.extensionName)) ext.dispose();
  }

  const out = await io.writeBinary(doc);

  const backup = path.join(backupDir, rel);
  if (!fs.existsSync(backup)) {
    fs.mkdirSync(path.dirname(backup), { recursive: true });
    fs.copyFileSync(file, backup);
  }
  fs.writeFileSync(file, out);

  before += sizeBefore;
  after += out.byteLength;
  converted++;
  console.log(
    `  ok    ${rel.padEnd(28)} ` +
    `${(sizeBefore / 1048576).toFixed(2)} -> ${(out.byteLength / 1048576).toFixed(2)} MB ` +
    `(was ${compressed.join('+')})  ${out.byteLength} bytes`,
  );
}

console.log(
  `\n${converted} converted, ${skipped} skipped. ` +
  `${(before / 1048576).toFixed(2)} -> ${(after / 1048576).toFixed(2)} MB. ` +
  `Originals in assets/_backup/pre-decompress/`,
);
