#!/usr/bin/env node
// Guard the native window coordinate conversion and rail without booting the emulator.
// It intentionally needs neither an Android device nor a Gradle build.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, 'app/src/main/java/com/havalh6/viewer', file), 'utf8')
  .replace(/\r\n/g, '\n');
const source = read('MainActivity.java');
function checkDrawerPrivacy(shell) {
  const setup = shell.slice(shell.indexOf('private void setupNativeLauncherUI('),
    shell.indexOf('private android.widget.LinearLayout buildModeDrawer('));
  assert.match(setup, /for \(ResolveInfo info : byPkg\.values\(\)\)/);
  assert.doesNotMatch(setup, /Log\.\w+\([^;]*\b(?:pkg|labelStr|pinnedLabel|isUserHidden)\b/);
  assert.doesNotMatch(shell, /Log\.\w+\([^;]*"Launcher unhidden /);
}
checkDrawerPrivacy(source);
assert.throws(() => checkDrawerPrivacy(source.replace('info : byPkg.values()', 'info : apps')));
assert.throws(() => checkDrawerPrivacy(source.replace('dockItemsByPackage.clear();', 'Log.w(TAG, labelStr);')));
const home = read('NativeHome.java');
const focus = read('NativeFocusPopup.java');

function assertLayout(shell, page, panel = focus) {
  if (!shell.includes('Rect popupWorkspaceBounds()')
      || !shell.includes('headerBottomOnDisplay - origin.top')
      || !shell.includes('dockLocation[1] - origin.top - gap')
      || !shell.includes('return new Rect(0, popupTop, origin.width(), popupBottom);')
      || !page.includes('Rect workspace = activity.popupWorkspaceBounds()')
      || !page.includes('!area.intersect(workspace)) area.set(workspace)')
      || !page.includes('desktop.popupBounds()')
      || !page.includes('new NativeFocusPopup(this, shade, (NativePanels.Panel) body)')
      || !panel.includes('Rect area = home.desktop.popupBounds(expanded)')
      || !panel.includes('Rect workspace = home.activity.popupWorkspaceBounds()')
      || !panel.includes('!area.intersect(workspace)) area.set(workspace)')
      || !panel.includes('place(frame, area.left, area.top, area.width(), area.height())')) {
    throw new Error('Native popups must fit between the real header and the dock.');
  }
  if (!shell.includes('band.offset(-origin.left, -origin.top)')
      || !page.includes('desktop.setBoardBand(frame.left,frame.top,frame.bottom)')
      || !page.includes('desktop.carGapBounds()')
      || !page.includes('gap.left+dp(10) : board.left')
      || !page.includes('board.bottom-dp(42)')
      || !page.includes('flag("cameraShortcutEnabled",false)')) {
    throw new Error('The optional camera action must follow the free columns in the widget board.');
  }
  if (!shell.includes('new NativeHome(this, new TripBridge(tripRecorder), isProbablyEmulator())')
      || !page.includes('signals.put("app.viewer.demo", demo ? "1" : "0")')
      || !page.includes('scene.setPowerPreview(demo)')
      || shell.includes('evaluateJavascript') || page.includes('android.webkit')) {
    throw new Error('Native DEMO must be gated by the emulator check.');
  }
}
assertLayout(source, home);
assert.throws(() => assertLayout(source, home, focus.replace('area.intersect(workspace)', 'false')), /header/);
assert.throws(() => assertLayout(source, home, focus.replace('popupBounds(expanded)', 'popupBounds(false)')), /header/);
assert.throws(() => assertLayout(source, home, focus.replace('area.width()', 'area.width() - 24')), /header/);
assert.throws(() => assertLayout(source, home.replace('area.intersect(workspace)', 'false')), /header/);
assert.throws(() => assertLayout(source.replace('dockLocation[1] - origin.top - gap', '0'), home), /header/);
assert.throws(() => assertLayout(source, home.replace('board.bottom-dp(42)', '0')), /camera/);
assert.throws(() => assertLayout(source, home.replace('setPowerPreview(demo)', 'setPowerPreview(true)')), /DEMO/);
if (!source.includes('applyImpulseReserveBandGeometry()')
    || !source.includes('new int[] { 0x52000000, 0xA6000000 }')) {
  throw new Error('Impulse reserve must be represented by the translucent native bottom band.');
}
if (!source.includes('alignQuickCardsToWidgetBoard()')
    || !source.includes('Math.round(5 * density)')
    || !/DOCK_SURFACE_CARDS\.equals\(dockSurfaceMode\)\s*\?\s*0\s*:\s*Math\.round\(12 \* density\)/.test(source)) {
  throw new Error('Quick cards must align to the widget board and retain the requested 5dp offset.');
}
if (!source.includes('class QuickCardGraphicView extends View')
    || !source.includes('case "navigation": drawNavigation')
    || !source.includes('case "tires": drawTires')
    || !source.includes('case "driveMode": drawDriveMode')
    || !source.includes('case "powerMode": drawPowerMode')
    || !source.includes('case "regen": drawRegen')
    || !source.includes('case "roof": drawRoof')
    || !source.includes('quickCardGraphics.put(descriptor.id, graphic)')) {
  throw new Error('CoffeeOS-style native card graphics contract is missing.');
}
if (!source.includes('android.graphics.Path body = new android.graphics.Path()')
    || !source.includes('android.graphics.Path shell = new android.graphics.Path()')
    || !source.includes('float[] xs = {w * .29f')) {
  throw new Error('Vehicle top-view graphics for tyres and panoramic roof are missing.');
}
if (!source.includes('payload.optString("artDataUrl", "")')
    || !source.includes('BitmapFactory.decodeByteArray')) {
  throw new Error('Native media card must render artwork from the now-playing payload.');
}
if (!source.includes('int max = Math.min(rawCards.length(), 16);')) {
  throw new Error('Native payload limit must retain the complete functional card catalog.');
}

console.log('Native shell geometry and rail contracts passed.');
