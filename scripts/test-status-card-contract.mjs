/* Source-level status-card contract. It guards provenance, physical mapping,
 * dedicated navigation and the Android quick-card renderer without a device. */
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const assets = process.env.VIEWER_ASSETS_DIR || resolve(root, 'assets');
const native = readFileSync(resolve(root, 'app/src/main/java/com/havalh6/viewer/MainActivity.java'), 'utf8').replace(/\r\n/g, '\n');

function block(source, token) {
  const start = source.indexOf(token);
  assert.ok(start >= 0, `missing ${token}`);
  const brace = source.indexOf('{', start);
  let depth = 0;
  for (let i = brace; i < source.length; i++) {
    if (source[i] === '{') depth++;
    if (source[i] === '}' && --depth === 0) return source.slice(start, i + 1);
  }
  throw new Error(`unterminated ${token}`);
}
function all(source, values, label) {
  for (const value of values) assert.ok(source.includes(value), `${label}: missing ${value}`);
}

for (const asset of ['base.png', 'door-fl-cavity-v1.png', 'door-fr-cavity-v1.png', 'door-rl-cavity-v1.png', 'door-rr-cavity-v1.png', 'door-fl-closed-v4.png', 'door-fr-closed-v4.png', 'door-rl-closed-v4.png', 'door-rr-closed-v4.png', 'door-fl-open-v3.png', 'door-fr-open-v3.png', 'door-rl-open-v3.png', 'door-rr-open-v3.png', 'tailgate-open-v2.png', 'roof-glass-fixed-v3.png', 'roof-glass-front-v3.png', 'window-fl-open-v2.png', 'window-fl-partial-v2.png']) {
  assert.ok(existsSync(resolve(assets, 'ui/vehicle-status', asset)), `missing aligned vehicle layer ${asset}`);
}

all(native, [
  '"openVehicleStatus"', 'case "status": drawVehicleStatus',
  'drawVehicleStatus(', 'sanitizeOpeningStates(', 'descriptor.openingStates',
  'Vehicle status. ', 'getAssets().open("www/assets/ui/tires-top-view-v1.png")',
  'getStatusVehicleBitmap("base.png")', '"door-rl-open-v3.png"',
  '"door-rr-open-v3.png"', '"tailgate-open-v2.png"', '"door-fl-closed-v4.png"',
  'vividRed.setSaturation(1.55f)',
  'demoBadge.setTag("frostAccent")', 'demoBadge.setText("DEMO")',
  'demoBadge.setTextSize(8f)', 'demoBadge.setLetterSpacing(0.10f)',
  'demoBadgeLp.rightMargin = Math.round(7 * density)',
], 'native renderer, accessibility, and shared demo badge');
assert.match(native, /demoBadge\.setVisibility\(card\.demo \? View\.VISIBLE : View\.GONE\)/,
  'native DEMO badge must be controlled solely by descriptor.demo');
assert.match(native, /String\[\] labels = \{"driver door", "front passenger door", "rear left door",\s*"rear right door", "tailgate"\}/,
  'native accessibility must name every physical opening');

const nativeStatus = block(native, '        private void drawVehicleStatus(');
all(nativeStatus, [
  '"door-fl-closed-v4.png"', '"door-fr-closed-v4.png"',
  '"door-rl-closed-v4.png"', '"door-rr-closed-v4.png"',
  '"door-fl-cavity-v1.png"', '"door-fr-cavity-v1.png"',
  '"door-rl-cavity-v1.png"', '"door-rr-cavity-v1.png"',
  '"door-fl-open-v3.png"', '"door-fr-open-v3.png"',
  '"door-rl-open-v3.png"', '"door-rr-open-v3.png"', '"tailgate-open-v2.png"',
], 'native renderer aligned closed/open layer mapping');
assert.match(nativeStatus,
  /String opening\s*=\s*i\s*<\s*openings\.length\s*\?\s*openings\[i\]\s*:\s*"unknown";\s*if\s*\(\s*"open"\.equals\(opening\)\s*\)\s*continue;/,
  'native renderer must skip the matching closed layer while that door is open');
all(nativeStatus, [
  '* 1.08f', 'float left = (w - imageW) * .5f',
  'float top = -h * .019f', 'drawStatusRoof(c, vehicleRect)',
  'drawStatusSeatBelts(c, vehicleRect)',
], 'native centered visual-only status-card geometry');
// Sized FROM the card rather than pinned to one multiplier: the vehicle scales
// with the view's height and is capped by its width, and the readouts scale
// with the smaller dimension. Pinning the literals meant every deliberate
// resize failed the contract instead of a regression doing so.
assert.match(nativeStatus, /float imageH = h \* [\d.]+f/,
  'status vehicle height must scale with the card');
assert.match(nativeStatus, /Math\.min\(imageW, w \* \.\d+f\)/,
  'status vehicle width must stay capped by the card');
assert.match(nativeStatus, /(?:float valueSize = Math\.max|paint\.setTextSize\(Math\.max)\([\d.]+f, Math\.min\(w, h\) \* \.\d+f\)/,
  'status tyre pressures must scale with the card');
assert.ok(!nativeStatus.includes('drawCircle'),
  'status corner readouts must contain no dots');
assert.ok(!nativeStatus.includes('float textLeft'),
  'native compact status card must not render a competing text-summary column');
// ANTI_ALIAS_FLAG smooths shapes, not bitmap sampling. base.png is 494x675
// drawn into roughly 70px; without FILTER_BITMAP_FLAG that downscale samples
// nearest-neighbour and the vehicle reads as jagged.
// Matched on the three-flag construction, which is unique to the quick-card
// canvas. A file-wide ANTI_ALIAS/FILTER_BITMAP search passed vacuously off an
// unrelated paint that already had both flags, so it could never have failed.
assert.match(native, /ANTI_ALIAS_FLAG\s*\|\s*android\.graphics\.Paint\.FILTER_BITMAP_FLAG\s*\|\s*android\.graphics\.Paint\.DITHER_FLAG/,
  'the quick-card canvas must filter the rasters it downscales');
all(native, [
  'seatBeltStates', 'sunroofLevel', 'curtainLevel',
  'sanitizeSeatBeltStates(', 'raw.optInt("sunroofLevel", 0)',
  'raw.optInt("curtainLevel", 0)',
], 'native status descriptor must receive restraint and roof position state');

function checkNativeStatus(activity, home, panel) {
  assert.ok(activity.includes('telemetryBatch.drain(home::setSignal)'));
  assert.ok(home.includes('panels.setSignal(key,value)'));
  assert.ok(home.includes('scene.setVehicleSignal(key,value)'));
  assert.ok(panel.includes('NativePanelStatus.build(panel)'));
  assert.ok(!activity.includes('android.webkit.WebView'));
}
const home = readFileSync(resolve(root, 'app/src/main/java/com/havalh6/viewer/NativeHome.java'), 'utf8');
const panel = readFileSync(resolve(root, 'app/src/main/java/com/havalh6/viewer/NativePanels.java'), 'utf8');
checkNativeStatus(native, home, panel);
assert.throws(() => checkNativeStatus(native, home.replace('scene.setVehicleSignal(key,value)', ''), panel));
assert.throws(() => checkNativeStatus(native, home, panel.replace('NativePanelStatus.build(panel)', '')));
console.log('status-card contracts: ok');
