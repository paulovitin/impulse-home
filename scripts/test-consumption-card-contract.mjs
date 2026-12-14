import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const read = (p) => readFileSync(resolve(root, p), 'utf8').replace(/\r\n/g, '\n');
const SOURCE = {
  java: read('app/src/main/java/com/havalh6/viewer/MainActivity.java'),
  renderer: read('app/src/main/java/com/havalh6/viewer/TripMapRenderer.java'),
  store: read('app/src/main/java/com/havalh6/viewer/TripStore.java'),
  recorder: read('app/src/main/java/com/havalh6/viewer/TripRecorder.java'),
  files: read('app/src/main/java/com/havalh6/viewer/TripExport.java'),
  provider: read('app/src/main/java/com/havalh6/viewer/TripExportProvider.java'),
  manifest: read('app/src/main/AndroidManifest.xml'),
  gwm: read('app/src/main/java/com/havalh6/viewer/GwmRebootService.java'),
  link: read('app/src/main/java/com/havalh6/viewer/TripExportLink.java'),
};

function javaMethod(text, signature) {
  const start = text.indexOf(signature);
  if (start < 0) return null;
  const brace = text.indexOf('{', start + signature.length);
  let depth = 0;
  for (let i = brace; i < text.length; i++) {
    if (text[i] === '{') depth++;
    if (text[i] === '}' && --depth === 0) return text.slice(start, i + 1);
  }
  return null;
}

const CHECKS = {
  // A card id with no `case` falls through to a generic ring (docs/architecture/ui-surfaces.md).
  'rail card has its own native painter': ({ java }) =>
    /case "consumption": drawEnergy\(/.test(java) && /private void drawEnergy\(/.test(java),
  'native parses the seven-day bars': ({ java }) =>
    /descriptor\.energyBars = parseEnergyBars\(raw\.optString\("energyBars"/.test(java),
  'map snapshot carries OSM attribution': ({ renderer }) =>
    renderer.includes('"© OpenStreetMap contributors"') && /canvas\.drawText\(ATTRIBUTION/.test(renderer),
  // The OSM tile usage policy requires an identifying User-Agent.
  'tile requests identify the app': ({ renderer }) =>
    /setRequestProperty\("User-Agent", USER_AGENT\)/.test(renderer),
  'export runs on its own thread': ({ recorder }) => {
    const start = javaMethod(recorder, 'synchronized String exportTrips(') || '';
    return start.includes('new Thread(() -> runExport(s, only), "h6-trip-export")') && start.includes('exportThread.start();')
      && !/^\s*runExport\(/m.test(start);
  },
  // "Everything recorded": the export reads every sample, never a strided subset.
  'export keeps every sample': ({ store }) => {
    const body = javaMethod(store, 'ExportCount exportTrips(') || '';
    return /FROM trip_points"\s*\+\s*" WHERE start_ms = \? ORDER BY t"/.test(body)
      && !/stride|% \w+ != 0/.test(body) && body.includes('tripWithRoute(startMs, true)');
  },
  // All three files are prepared before the first public move.
  'a half-written export never looks finished': ({ recorder, files }) => {
    const body = javaMethod(recorder, 'private void runExport(') || '';
    const publish = javaMethod(files, 'void publish(') || '';
    const zip = publish.indexOf('zip(zipTmp, jsonTmp, csvTmp)');
    return body.includes('new java.io.FileOutputStream(files.jsonTmp)') && body.includes('new java.io.FileOutputStream(files.csvTmp)')
      && body.includes('files.publish()') && zip >= 0 && publish.indexOf('.renameTo(target)') > zip;
  },
  'export provider serves only export zips, read-only': ({ provider, manifest }) => {
    const resolve = javaMethod(provider, 'private static File resolve(') || '';
    const open = javaMethod(provider, 'public ParcelFileDescriptor openFile(') || '';
    const entry = (manifest.match(/<provider\s+android:name="\.TripExportProvider"[^>]*>/) || [''])[0];
    return resolve.includes('!TripExport.isZipName(name)') && resolve.includes('uri.getPathSegments().size() != 1')
      && open.includes('if (!"r".equals(mode)) throw') && open.includes('MODE_READ_ONLY')
      && entry.includes('android:exported="false"') && entry.includes('android:grantUriPermissions="true"');
  },
  'bluetooth send only where the head unit has it': ({ recorder }) =>
    /o\.put\("bluetooth", TripExportProvider\.canSendBluetooth\(app\)\);/.test(javaMethod(recorder, 'private void runExport(') || ''),
  // EXPORTAR VIAGEM / SELECIONAR: the trip in view, or the ticked ones, and nothing else.
  'one trip or a selection exports only those trips': ({ store }) => {
    const body = javaMethod(store, 'ExportCount exportTrips(') || '';
    return body.includes('if (only == null || only.contains(c.getLong(0))) starts.add(c.getLong(0));');
  },
  // Daily and all-time totals cover every trip: a selection carrying them would misstate it.
  'a selection never carries the all-time totals': ({ store }) =>
    /\(only == null \? ",\\"totals\\":" \+ totalsJson\(\)/.test(javaMethod(store, 'ExportCount exportTrips(') || ''),
  // The MMI ships the Bluetooth share unexported, so it is started through
  // Shizuku, as root there: no shell, a share activity and an export zip only.
  'Shizuku share runs no shell and checks its arguments': ({ gwm }) => {
    const body = javaMethod(gwm, 'public int shareFile(') || '';
    return body.includes('!COMPONENT.matcher(component).matches()') && body.includes('!EXPORT_DIR.matcher(parent).matches()')
      && body.includes('!TripExport.isZipName(zip.getName())') && body.includes('exec(new String[] {')
      && !/"(sh|\/system\/bin\/sh)"|"-c"/.test(body);
  },
  // QR CODE: the server answers only on the unit's Wi-Fi, never the car's internal networks.
  'export link answers only on Wi-Fi': ({ link }) =>
    (javaMethod(link, 'private static void serve(') || '').includes('if (!onWifi(conn.getLocalAddress())) continue;')
    && (javaMethod(link, 'private static List<InetAddress> wifiAddresses(') || '').includes('TripExport.isWifiInterface(ni.getName())'),
  // Driving settings (TripSetting): the recorder listens for them and every export carries them,
  // so a result can be put down to the mode it was driven in.
  'settings reach the recorder and the export': ({ recorder, store }) =>
    /TripSetting\.KEY_DRIVE_MODE, TripSetting\.KEY_POWER_MODE, TripSetting\.KEY_RESERVE, TripSetting\.KEY_SOC_TARGET\)\);/.test(recorder)
    && (javaMethod(store, 'ExportCount exportTrips(') || '').includes('putSettings(trip);')
    && (javaMethod(store, 'String tripJson(') || '').includes('putSettings(trip);'),
};

const MUTANTS = {
  'rail card has its own native painter': (s) => ({ ...s, java: s.java.replace(
    'case "consumption": drawEnergy(canvas, w, h, accent, muted, strong); break;', '') }),
  'native parses the seven-day bars': (s) => ({ ...s, java: s.java.replace(
    'descriptor.energyBars = parseEnergyBars(raw.optString("energyBars", ""));', '') }),
  'map snapshot carries OSM attribution': (s) => ({ ...s, renderer: s.renderer.replace(
    'canvas.drawText(ATTRIBUTION, WIDTH - tw - 5, HEIGHT - 5, text);', '') }),
  'tile requests identify the app': (s) => ({ ...s, renderer: s.renderer.replace(
    'conn.setRequestProperty("User-Agent", USER_AGENT);', '') }),
  'export runs on its own thread': (s) => ({ ...s, recorder: s.recorder.replace(
    '        exportThread.start();\n', '        runExport(s, only);\n') }),
  'export keeps every sample': (s) => ({ ...s, store: s.store.replace(
    '                    while (c.moveToNext()) {\n                        if (n.points > before)',
    '                    int stride = 2, i = 0;\n                    while (c.moveToNext()) {\n                        if (i++ % stride != 0) continue;\n                        if (n.points > before)') }),
  'a half-written export never looks finished': (s) => ({ ...s, recorder: s.recorder.replace(
    'new java.io.FileOutputStream(files.jsonTmp)', 'new java.io.FileOutputStream(json)') }),
  'export provider serves only export zips, read-only': (s) => ({ ...s, provider: s.provider.replace(
    'if (!TripExport.isZipName(name) || uri.getPathSegments().size() != 1)', 'if (name == null)') }),
  'bluetooth send only where the head unit has it': (s) => ({ ...s, recorder: s.recorder.replace(
    'TripExportProvider.canSendBluetooth(app)', 'true') }),
  'one trip or a selection exports only those trips': (s) => ({ ...s, store: s.store.replace(
    'if (only == null || only.contains(c.getLong(0))) starts.add(c.getLong(0));', 'starts.add(c.getLong(0));') }),
  'a selection never carries the all-time totals': (s) => ({ ...s, store: s.store.replace(
    '(only == null ? ",\\"totals\\":" + totalsJson()', '("" == null ? "" : ",\\"totals\\":" + totalsJson()') }),
  'Shizuku share runs no shell and checks its arguments': (s) => ({ ...s, gwm: s.gwm.replace(
    '                || !TripExport.isZipName(zip.getName()) || !zip.isFile()) return -1;', '                || !zip.isFile()) return -1;') }),
  'export link answers only on Wi-Fi': (s) => ({ ...s, link: s.link.replace(
    '                    if (!onWifi(conn.getLocalAddress())) continue;\n', '') }),
  'settings reach the recorder and the export': (s) => ({ ...s, store: s.store.replace(
    '                if (trip == null) continue;\n                putSettings(trip);\n', '                if (trip == null) continue;\n') }),
};

const changed = (a, b) => Object.keys(a).some((k) => a[k] !== b[k]);

for (const [name, check] of Object.entries(CHECKS)) {
  assert.ok(check(SOURCE), `energy contract: ${name}`);
  const mutate = MUTANTS[name];
  assert.ok(mutate, `negative control missing for: ${name}`);
  const broken = mutate(SOURCE);
  assert.ok(changed(SOURCE, broken), `negative control did not change the source: ${name}`);
  assert.ok(!check(broken), `negative control still passes (check does not bite): ${name}`);
}

console.log(`energy (consumption) card contracts: ok (${Object.keys(CHECKS).length} checks, each negative-controlled)`);
