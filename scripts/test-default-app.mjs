#!/usr/bin/env node
/*
 * Idle media and navigation cards launch a saved default app.
 * With none saved, the tap opens the installed-app list; the same list is
 * the ⋯ row while the rail is in card edit.
 *
 * Run: node scripts/test-default-app.mjs
 */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const java = readFileSync(
  resolve(root, 'app/src/main/java/com/havalh6/viewer/MainActivity.java'), 'utf8',
).replace(/\r\n/g, '\n');

function blockFrom(source, token, label = token) {
  const start = source.indexOf(token);
  assert.ok(start >= 0, `missing ${label}`);
  const brace = source.indexOf('{', start);
  let depth = 0;
  for (let i = brace; i < source.length; i++) {
    if (source[i] === '{') depth++;
    if (source[i] === '}' && --depth === 0) return source.slice(start, i + 1);
  }
  throw new Error(`unterminated ${label}`);
}

assert.match(java, /private boolean isDefaultAppCommand\(String command\)/,
  'native must recognise the default-app command');
assert.match(java, /"pickDefaultApp:media"\.equals\(command\)/,
  'native relays the media row');
assert.match(java, /"pickDefaultApp:navigation"\.equals\(command\)/,
  'native relays the navigation row');
assert.match(java, /!isDefaultAppCommand\(command\)\) continue/,
  'a row native does not recognise is still dropped');

const change = readFileSync(resolve(root, 'app/src/main/java/com/havalh6/viewer/NativeLauncherChange.java'), 'utf8');
function checkPackageRefresh(shell, policy = change) {
  assert.match(shell, /pkgFilter\.addAction\(Intent\.ACTION_PACKAGE_ADDED\)/,
    'installs and completed updates must reach the launcher');
  const event = blockFrom(shell, '    void onLauncherPackageEvent(');
  assert.match(shell, /pkgFilter\.addAction\(Intent\.ACTION_PACKAGE_CHANGED\)/, 'component changes reach the launcher');
  assert.match(policy, /ACTION_PACKAGE_ADDED\.equals\(action\) \|\| Intent\.ACTION_PACKAGE_CHANGED\.equals\(action\)\) \{\s*return REFRESH;/,
    'updates and component changes reload the catalog');
  assert.match(event, /if \(change == NativeLauncherChange\.REFRESH\) rebindDockPackage\(pkg, true\)/,
    'the installed package refreshes both shortcuts and the open picker');
  assert.match(event, /NativeLauncherChange\.resolve\(action,\s*intent\.getBooleanExtra\(Intent\.EXTRA_REPLACING, false\)\);\s*if \(change == NativeLauncherChange\.IGNORE\) return;/,
    'the temporary removal in an update must not clear user settings');
  assert.match(policy, /if \(!replacing && \(Intent\.ACTION_PACKAGE_REMOVED\.equals\(action\)\s*\|\| Intent\.ACTION_PACKAGE_FULLY_REMOVED\.equals\(action\)\)\) return REMOVE;\s*return IGNORE;/,
    'the temporary removal in an update must not clear user settings');
  assert.match(event, /packageIconBitmaps\.remove\(pkg\);\s*packageIconMiss\.remove\(pkg\);/,
    'both icon cache entries expire on package changes');
  assert.match(event, /else removeDockPackage\(pkg, false\);/, 'an uninstall removes the old row');
  const rebind = blockFrom(shell, '    private void rebindDockPackage(String pkg, boolean installed)');
  assert.match(rebind, /info != null && !excludedFromAppRow\(pkg\)[\s\S]*NativeLauncherChange\.rowIndex\([\s\S]*if \(row == null\) \{\s*row = makeDockItem\(/,
    'a new launcher entry adds one shortcut and respects exclusions');
  assert.match(rebind, /notifyAppsCatalogChanged\(\);\s*\}$/,
    'both app slots and the open default picker must refresh');
  assert.match(rebind, /byPkg = launcherAppsByPackage\(pm\.queryIntentActivities\(mainIntent, 0\)\);\s*ResolveInfo info = byPkg\.get\(pkg\);/,
    'a package refresh uses the first launcher entry just like startup');
  assert.match(rebind, /bindRecentSlots\(pm, byPkg\);/,
    'the strip and recent apps share the same package map');
}
checkPackageRefresh(java);
assert.throws(() => checkPackageRefresh(java.replace('intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)', 'false')),
  /temporary removal/);
assert.throws(() => checkPackageRefresh(java, change.replace('!replacing &&', 'true &&')), /temporary removal/);
assert.throws(() => checkPackageRefresh(java.replaceAll('packageIconMiss.remove(pkg);', '')), /icon cache/);
assert.throws(() => checkPackageRefresh(java, change.replace('ACTION_PACKAGE_CHANGED', 'ACTION_PACKAGE_REMOVED')),
  /component changes/);
assert.throws(() => checkPackageRefresh(java.replaceAll('bindRecentSlots(pm, byPkg);', 'bindRecentSlots(pm, apps);')),
  /same package map/);

console.log('default-app contracts: ok');
