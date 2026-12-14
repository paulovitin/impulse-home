import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const assets = process.env.VIEWER_ASSETS_DIR || resolve(root, 'assets');

const { sizes } = JSON.parse(readFileSync(new URL('./fixtures/catalog.json', import.meta.url)));
const editor = readFileSync(resolve(root, 'app/src/main/java/com/havalh6/viewer/NativeDesktopEditor.java'), 'utf8');

function check(types, source, exists = existsSync) {
  assert.ok(source.includes('"assets/ui/widget-thumbs/" + kind.id + (desktop.isLightTheme() ? "-light.webp" : "-dark.webp")'));
  assert.ok(types.length >= 10, 'catalogue parsed: ' + types.join(','));
  for (const t of types) {
    if (t === 'clock') continue;
    for (const theme of ['dark', 'light']) {
      const file = resolve(assets, 'ui/widget-thumbs', `${t}-${theme}.webp`);
      assert.ok(exists(file), `missing thumbnail ${t}-${theme}.webp`);
    }
  }
}

const types = Object.keys(sizes);
check(types, editor);
assert.throws(() => check(types, editor, f => !f.endsWith('media-light.webp') && existsSync(f)));
assert.throws(() => check([...types, 'missing'], editor));
assert.throws(() => check(types, editor.replace('-light.webp', '-dark.webp')));
console.log('PASS widget thumbnails, both themes and missing files');
