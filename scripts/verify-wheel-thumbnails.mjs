import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import sharp from 'sharp';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const assets = process.env.VIEWER_ASSETS_DIR || path.join(root, 'assets');
const source = await fs.readFile(path.join(root, 'app/src/main/java/com/havalh6/viewer/NativeControls.java'), 'utf8');
const catalog = source.match(/String\[\]\[\] WHEELS = \{([\s\S]*?)\};/);
if (!catalog) throw new Error('Could not find NativeControls.WHEELS');
// The stock selector resolves to the current trim's actual wheel key.
const keys = [...catalog[1].matchAll(/\{\s*"([^"]+)"/g)].map(m => m[1]).filter(key => key !== 'stock');
if (!keys.length) throw new Error('Wheel catalog is empty');

for (const key of keys) {
  const file = path.join(assets, 'wheel-thumbnails', `${key}.png`);
  const image = sharp(file);
  const metadata = await image.metadata();
  if (metadata.width !== 160 || metadata.height !== 160 || metadata.format !== 'png') {
    throw new Error(`${key}: expected a 160x160 PNG, got ${metadata.width}x${metadata.height} ${metadata.format}`);
  }
  const stats = await image.stats();
  const alpha = stats.channels[3];
  if (!alpha || alpha.max === 0) throw new Error(`${key}: thumbnail is fully transparent`);
}

console.log(`Verified ${keys.length} pre-rendered wheel thumbnails (160x160 PNG).`);
