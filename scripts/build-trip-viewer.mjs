/**
 * The trip viewer as one file (docs/features/trip-viewer.md): trip-viewer/viagens.html with every
 * tag marked data-inline replaced by the file it names, so the page opens from a USB stick or a
 * synced folder with nothing beside it but the car's data. Not downleveled: it runs on a PC's
 * browser, not on the car.
 *
 *   node scripts/build-trip-viewer.mjs [out-file]   (default: build/trip-viewer/Impulse Viagens.html)
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const srcDir = path.join(root, 'trip-viewer');

/** The page with its marked tags inlined. Pure over the files it reads: test-trip-viewer.mjs. */
export function buildTripViewer() {
  let html = fs.readFileSync(path.join(srcDir, 'viagens.html'), 'utf8');
  const read = (rel) => fs.readFileSync(path.resolve(srcDir, rel), 'utf8');
  let n = 0;
  html = html.replace(/<link rel="stylesheet" href="([^"]+)" data-inline>/g, (m, rel) => {
    n++;
    return '<style>\n' + read(rel) + '\n</style>';
  });
  html = html.replace(/<script src="([^"]+)" data-inline><\/script>/g, (m, rel) => {
    n++;
    // A "</script" inside the code would end the tag early.
    return '<script>\n' + read(rel).replace(/<\/script/gi, '<\\/script') + '\n</script>';
  });
  if (n !== 3) throw new Error('trip viewer: expected 3 inlined files, found ' + n);
  return html;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const out = path.resolve(process.argv[2] || path.join(root, 'build', 'trip-viewer', 'Impulse Viagens.html'));
  fs.mkdirSync(path.dirname(out), { recursive: true });
  fs.writeFileSync(out, buildTripViewer());
  console.log('trip viewer: ' + out + ' (' + Math.round(fs.statSync(out).size / 1024) + ' KB)');
}
