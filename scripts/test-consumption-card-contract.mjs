/*
 * Source-level contract for the ENERGY workspace (card / widget type
 * `consumption`): widget, popup, native rail card and trip map snapshot.
 *
 * Every check is a function of the source text, and each one is also run
 * against a deliberately broken copy: a check that still passes on the broken
 * copy is decoration, not a gate (docs/engineering, "negative-control every assertion
 * you add").
 */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const read = (p) => readFileSync(resolve(root, p), 'utf8').replace(/\r\n/g, '\n');
const SOURCE = {
  html: read('index.html'),
  java: read('app/src/main/java/com/havalh6/viewer/MainActivity.java'),
  renderer: read('app/src/main/java/com/havalh6/viewer/TripMapRenderer.java'),
  store: read('app/src/main/java/com/havalh6/viewer/TripStore.java'),
  recorder: read('app/src/main/java/com/havalh6/viewer/TripRecorder.java'),
  files: read('app/src/main/java/com/havalh6/viewer/TripExport.java'),
  provider: read('app/src/main/java/com/havalh6/viewer/TripExportProvider.java'),
  manifest: read('app/src/main/AndroidManifest.xml'),
  hub: read('app/src/main/java/com/havalh6/viewer/ImpulseHubClient.java'),
  main: read('app/src/main/java/com/havalh6/viewer/MainActivity.java'),
  link: read('app/src/main/java/com/havalh6/viewer/TripExportLink.java'),
};

function method(text, name) {
  const start = text.indexOf(`  ${name}(`);
  if (start < 0) return null;
  const brace = text.indexOf('{', start);
  let depth = 0;
  for (let i = brace; i < text.length; i++) {
    if (text[i] === '{') depth++;
    if (text[i] === '}' && --depth === 0) return text.slice(start, i + 1);
  }
  return null;
}

// Every <style> block: the card rules do not live in the first one, and
// scanning only that made a descendant-span check pass vacuously once.
// A Java method from its signature to its closing brace.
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
// eslint-disable-next-line no-new-func
const pure = (html, name) => new Function(`return function ${(method(html, name) || '').trim()}`)();

const css = (html) => (html.match(/<style[^>]*>[\s\S]*?<\/style>/g) || []).join('\n');
const noCommit = (body) => !!body && !/setState\s*\(/i.test(body);

const CHECKS = {
  // A per-signal / per-second path must never reach React (197 ms per commit on the car).
  'graph writes do not commit': ({ html }) => noCommit(method(html, '_setGraphValue')),
  'live paint path does not commit': ({ html }) =>
    ['_energyTick', '_paintEnergyCards', '_energyModel', '_energyReadLive', '_paintEnergyChart', '_energySample'].every((n) => noCommit(method(html, n))),
  'no consumptionRev state': ({ html }) => !/consumptionRev\s*:|\.consumptionRev\b/.test(html),
  // Replacing a parent's text would detach React's interpolation span.
  'paint writes inside the interpolation span': ({ html }) =>
    (method(html, '_paintEnergyCards') || '').includes(".querySelector('.sc-interp')"),
  // Owner decision 2026-09-13: km/L by default, L/100 km selectable.
  'fuel defaults to km/L': ({ html }) =>
    /fuel:\s*this\._energyFuelUnit === 'l100' \? 'l100' : 'kml'/.test(method(html, '_energyUnits') || ''),
  // The electric instant figure is derived, never a vehicle reading.
  'derived electric figure is labelled EST': ({ html }) =>
    /nowEvUnit:[^\n]*' · EST'/.test(method(html, '_energyModel') || ''),
  // {{ value }} renders as <span class="sc-interp">, so a descendant span rule
  // also restyles the value inside a sibling element.
  'no descendant span rules on the card': ({ html }) => css(html).split('}').every((rule) => {
    const selector = rule.slice(0, rule.indexOf('{'));
    return !/\.hv-energy[\w-]*\s+span/.test(selector);
  }),
  // A card id with no `case` falls through to a generic ring (docs/architecture/ui-surfaces.md).
  'rail card has its own native painter': ({ java }) =>
    /case "consumption": drawEnergy\(/.test(java) && /private void drawEnergy\(/.test(java),
  'native parses the seven-day bars': ({ java }) =>
    /descriptor\.energyBars = parseEnergyBars\(raw\.optString\("energyBars"/.test(java),
  // A data URL always contains ";", and the template splits an interpolated
  // style on it (docs/architecture/ui-surfaces.md): the map must be an <image href> (in the
  // route svg, so tiles and route letterbox together), never a style.
  'trip map is an image href, not a style': ({ html }) =>
    html.includes('<image class="hv-energy-map" href="{{ focusedConsumptionDetailMap }}"')
    && !/style="[^"]*focusedConsumptionDetailMap/.test(html),
  // The OSM tile licence requires attribution; it is drawn into the saved image.
  'map snapshot carries OSM attribution': ({ renderer }) =>
    renderer.includes('"© OpenStreetMap contributors"') && /canvas\.drawText\(ATTRIBUTION/.test(renderer),
  // The OSM tile usage policy requires an identifying User-Agent.
  'tile requests identify the app': ({ renderer }) =>
    /setRequestProperty\("User-Agent", USER_AGENT\)/.test(renderer),
  // The interactive map is driven imperatively: a drag must never commit.
  'live map does not commit': ({ html }) => ['_energyMapCreate', '_energyMapSync'].every((n) => noCommit(method(html, n))),
  // The shared map and chart (trips-and-recordings.md, step 10): the classic map stays the
  // default until the new one is measured on the car, and neither draws through React.
  'shared map is opt-in and does not commit': ({ html }) =>
    ['_energyGlSync', '_energyGlCreate', '_energyChartSync', '_energyChartCreate'].every((n) => noCommit(method(html, n)))
      && /localStorage\.getItem\('h6_energy_shared'\) === '1'/.test(method(html, '_energySharedOn') || ''),
  // A WebGL map left behind keeps its memory: closed popup, classic setting, page gone.
  'shared map is freed': ({ html }) => {
    const sync = method(html, '_energyMapSync') || '';
    return /m\.map\.remove\(\)/.test(method(html, '_energyGlCreate') || '')
      && sync.indexOf('this._energyGlDrop();') > sync.indexOf('return;')
      && /maps\[id\]\.destroy\(\);\n      delete maps\[id\];/.test(method(html, '_energyGlSync') || '')
      && html.includes('clearInterval(this._energyTimer);\n    this._energyGlDrop();');
  },
  // OSM licence: attribution on the interactive map too, not only on the snapshot.
  'live map carries OSM attribution': ({ html }) =>
    /credit\.textContent = '© OpenStreetMap contributors';/.test(method(html, '_energyMapCreate') || '')
      && /credit\.textContent = 'OpenFreeMap © OpenMapTiles · © OpenStreetMap contributors';/.test(method(html, '_energyGlCreate') || ''),
  // Owner, 2026-09-14: a board widget 4x2 or wider shows map / graph and data
  // side by side with no toggle; the 3x2 popup keeps its toggles.
  'wide widget shows both panes': ({ html }) => {
    const trips = method(html, '_energyTripsView') || '';
    const pop = method(html, '_energyPopupView') || '';
    return (method(html, '_consumptionWidgetView') || '').includes('const wide = popup ? this._energyPopupWideOn() : (w >= 4 && h >= 2);')
      && trips.includes("consumptionTripShowMap: !!t && (wide || tripView === 'map')")
      && trips.includes("consumptionTripShowData: !!t && (wide || tripView === 'data')")
      && pop.includes("consumptionHistShowData: wide || histView === 'data'")
      && html.includes("this._consumptionWidgetView(entry.item, 'popup')");
  },
  // Owner, 2026-09-19: no + / - anywhere (pinch and wheel zoom); both maps offer
  // fit-the-route once the view has moved; the pane opens the full map on a tap.
  'no zoom buttons, fit on the full map, tap opens it': ({ html }) => {
    const body = method(html, '_energyMapCreate') || '';
    return !body.includes('H6_ENERGY_ICONS.add') && !body.includes('H6_ENERGY_ICONS.remove')
      && /followBtn = button\(H6_ENERGY_ICONS\.fitScreen,/.test(body)
      && /followBtn\.style\.display = moved\(\) \? '' : 'none';/.test(body)
      && /if \(tap && !maxMode\) this\._setEnergyMapMax\(true\);/.test(body);
  },
  // FINALIZAR VIAGEM ends a trip for good: the button only opens a confirmation.
  'finishing a trip asks for confirmation': ({ html }) => {
    const ask = method(html, '_finishEnergyTrip') || '';
    const confirm = method(html, '_confirmFinishEnergyTrip') || '';
    return /energyFinishConfirm: true/.test(ask) && !/finishTrip\(\)/.test(ask)
      && /b\.finishTrip\(\)/.test(confirm)
      && html.includes('FinishConfirm }}">FINALIZAR</button>');
  },
  // EXPORTAR VIAGENS: a long history takes seconds to write. On the recorder's
  // worker it would hold back the signals being integrated, on the bridge thread
  // it would freeze the page; it gets a thread of its own and the page polls.
  'export runs on its own thread': ({ html, recorder }) => {
    const start = javaMethod(recorder, 'synchronized String exportTrips(') || '';
    const page = method(html, '_startEnergyExport') || '';
    return start.includes('new Thread(() -> runExport(s, only), "h6-trip-export")') && start.includes('exportThread.start();')
      && !/^\s*runExport\(/m.test(start)
      && /setTimeout\(poll, 1000\)/.test(page) && page.includes('b.getExportStatus()');
  },
  // "Everything recorded": the export reads every sample, never a strided subset.
  'export keeps every sample': ({ store }) => {
    const body = javaMethod(store, 'ExportCount exportTrips(') || '';
    return /FROM trip_points"\s*\+\s*" WHERE start_ms = \? ORDER BY t"/.test(body)
      && !/stride|% \w+ != 0/.test(body) && body.includes('tripWithRoute(startMs, true)');
  },
  // All three files are complete in the staging directory before the first one is
  // moved: a power cut mid-export leaves no file that looks like a finished export.
  'a half-written export never looks finished': ({ recorder, files }) => {
    const body = javaMethod(recorder, 'private void runExport(') || '';
    const publish = javaMethod(files, 'void publish(') || '';
    const zip = publish.indexOf('zip(zipTmp, jsonTmp, csvTmp)');
    return body.includes('new java.io.FileOutputStream(files.jsonTmp)') && body.includes('new java.io.FileOutputStream(files.csvTmp)')
      && body.includes('files.publish()') && zip >= 0 && publish.indexOf('.renameTo(target)') > zip;
  },
  'export note states what was written and where': ({ html }) => {
    const text = pure(html, '_energyExportText');
    const done = text({ state: 'done', trips: 3, points: 1200, dir: '/storage/emulated/0/HavalH6Viewer/exports',
      json: 'viagens-1.json', csv: 'viagens-1.csv' });
    return done.startsWith('3 viagens e 1200 amostras') && done.includes('/sdcard/HavalH6Viewer/exports')
      && done.includes('viagens-1.json') && done.includes('.csv')
      && /permissão/.test(text({ state: 'error', reason: 'permission' }))
      && html.includes('<sc-if value="{{ focusedConsumptionExportInSheet }}"');
  },
  // ENVIAR POR BLUETOOTH: the provider is the only door to shared storage it
  // opens, so it serves export zips by bare name, read-only, to granted callers only.
  'export provider serves only export zips, read-only': ({ provider, manifest }) => {
    const resolve = javaMethod(provider, 'private static File resolve(') || '';
    const open = javaMethod(provider, 'public ParcelFileDescriptor openFile(') || '';
    const entry = (manifest.match(/<provider\s+android:name="\.TripExportProvider"[^>]*>/) || [''])[0];
    return resolve.includes('!TripExport.isZipName(name)') && resolve.includes('uri.getPathSegments().size() != 1')
      && open.includes('if (!"r".equals(mode)) throw') && open.includes('MODE_READ_ONLY')
      && entry.includes('android:exported="false"') && entry.includes('android:grantUriPermissions="true"');
  },
  // The send button appears only where the recorder found a Bluetooth share,
  // and the page never asks the package manager while it renders.
  'bluetooth send only where the head unit has it': ({ html, recorder }) =>
    /o\.put\("bluetooth", TripExportProvider\.canSendBluetooth\(app\)\);/.test(javaMethod(recorder, 'private void runExport(') || '')
    && (method(html, '_energyExportCanSend') || '').includes("st.bluetooth === true")
    && html.includes('<sc-if value="{{ focusedConsumptionExportCanSend }}"')
    && !/bluetoothTarget|sendExportBluetooth/.test(method(html, '_consumptionWidgetView') || ''),
  // EXPORTAR VIAGEM / SELECIONAR: the trip in view, or the ticked ones, and nothing else.
  'one trip or a selection exports only those trips': ({ html, store }) => {
    const start = method(html, '_startEnergyExport') || '';
    const trips = method(html, '_energyTripsView') || '';
    const body = javaMethod(store, 'ExportCount exportTrips(') || '';
    return start.includes("b.exportTripsOf(starts.join(','))")
      && trips.includes("this._startEnergyExport(ev, t && !row.live ? [String(t.startMs)] : [])")
      && trips.includes('this._startEnergyExport(ev, pick.slice())')
      && body.includes('if (only == null || only.contains(c.getLong(0))) starts.add(c.getLong(0));');
  },
  // Daily and all-time totals cover every trip: a selection carrying them would misstate it.
  'a selection never carries the all-time totals': ({ store }) =>
    /\(only == null \? ",\\"totals\\":" \+ totalsJson\(\)/.test(javaMethod(store, 'ExportCount exportTrips(') || ''),
  // While selecting, a tap ticks a saved trip; it never opens one, and the open trip is not saved yet.
  'selecting ticks saved trips only': ({ html }) => {
    const trips = method(html, '_energyTripsView') || '';
    const toggle = method(html, '_toggleEnergyTripPick') || '';
    return trips.includes('onClick: (ev) => (pick ? this._toggleEnergyTripPick(r.key, r.live, ev) : this._selectEnergyTrip(r.key, ev)),')
      && /if \(live\) return;/.test(toggle) && noCommit(method(html, '_energyExportText'));
  },
  // The MMI ships the Bluetooth share unexported, so it is started as root - by Impulse's hub
  // now (ImpulseHubService.shareFile: no shell, content:// + grant, a share activity and an
  // export zip only, authority taken from the VERIFIED caller). This app holds no Shizuku: the
  // share must go to the hub with our caller token, and no shell may come back here.
  'unexported share goes through Impulse, never a shell here': ({ hub, main }) => {
    const call = javaMethod(hub, 'void shareFile(') || '';
    const share = javaMethod(main, 'private void shareViaImpulse(') || '';
    return call.includes('h.shareFile(caller.get(), component, path)')
      && share.includes('hub.shareFile(component, path,')
      && !/Runtime\.getRuntime\(\)\.exec\(/.test(main)
      && !/rikka\.shizuku/.test(main);
  },
  // Exported Bluetooth share: ClipData carries the URI so the read grant follows the Intent.
  'bluetooth send grants the zip through ClipData': ({ provider }) => {
    const body = javaMethod(provider, 'static boolean sendBluetooth(') || '';
    return body.includes('setClipData(ClipData.newRawUri(zipName, uri))')
      && body.includes('FLAG_GRANT_READ_URI_PERMISSION');
  },
  // QR CODE: the server listens only on the car's own hotspot, never a network it joined or its internal ones.
  'export link answers only on the car’s hotspot': ({ link }) =>
    link.includes('s.bind(new InetSocketAddress(hotspot, 0));')
    && (javaMethod(link, 'private static InetAddress hotspotAddress(') || '').includes('ipv4(a) != joined')
    && (javaMethod(link, 'private static List<InetAddress> wifiAddresses(') || '').includes('TripExport.isWifiInterface(ni.getName())'),
  // QR dialog must beat .hv-energy-confirm's z-index:8 and the settings sheet's 25.
  'QR dialog sits above the settings sheet': ({ html }) => {
    const confirmAt = html.indexOf('.hv-energy-confirm {');
    const qrAt = html.indexOf('.hv-energy-confirm.hv-energy-qrdialog { z-index:30; }');
    return confirmAt >= 0 && qrAt > confirmAt;
  },
  // Driving settings (TripSetting): the recorder listens for them and every export carries them,
  // so a result can be put down to the mode it was driven in.
  'settings reach the recorder and the export': ({ recorder, store }) =>
    /TripSetting\.KEY_DRIVE_MODE, TripSetting\.KEY_POWER_MODE, TripSetting\.KEY_RESERVE, TripSetting\.KEY_SOC_TARGET\b/.test((/ KEYS = new HashSet<>\(Arrays\.asList\(([^;]*)\)\);/.exec(recorder) || [])[1] || '')
    && (javaMethod(store, 'ExportCount exportTrips(') || '').includes('putSettings(trip);')
    && (javaMethod(store, 'String tripJson(') || '').includes('putSettings(trip);'),
  // A trip's camera video leaves the car only with the trips-and-video setting on, and only for
  // trips the driver chose, never with EXPORTAR TUDO.
  'video goes out only when switched on and chosen': ({ html, recorder }) =>
    (method(html, '_openEnergyExportQr') || '').includes("const video = this._tripGroupOn() && typeof b.startTripLink === 'function';")
    && (javaMethod(recorder, 'private List<TripExportSite.Trip> exportVideos(') || '').includes('if (starts == null || s == null) return out;')
    && (javaMethod(recorder, 'private void runExport(') || '').includes('exportOnly = only;'),
  // Closing the code stops the server at once. Closing the popup only hides it: a download under
  // way goes on, and the server closes itself 5 idle minutes later.
  'closing the code stops the link': ({ html }) =>
    (method(html, '_closeEnergyExportQr') || '').includes('b.stopExportLink()')
    && html.includes('energyTripPick: null, energyExportDialog: false, energyExportQr: null, energyDrive: null'),
  // Only chosen trips, only where the driver turned trips-and-video on; EXPORTAR TUDO has no NUVEM.
  'the cloud copy is asked for, trip by trip': ({ html }) =>
    (method(html, '_energyCanCloud') || '').includes('return this._tripGroupOn() && ')
    && (method(html, '_energyExportCanDrive') || '').includes('(this.state.energyExportStarts || []).length > 0')
    && html.split('{{ focusedConsumptionDriveOpen }}').length === 2
    && html.indexOf('{{ focusedConsumptionDriveOpen }}') > html.indexOf('data-export-dialog="1"'),
  // Without an account nothing offers to send; with one, only unsent trips from before it count as old.
  'sending needs a connected account': ({ html }) => {
    const old = (st) => new Function(`return ({ ${method(html, '_cloudOldTrips')} });`)()._cloudOldTrips.call({
      _recorderState: () => st, _recordings: { trips: [{ start: 1, end: 2 }, { start: 2, end: 3 }, { start: 3, end: 4, open: true }, { start: 6, end: 9 }] } });
    return old({ cloudOn: true, cloudSince: 8, cloudTrips: { 1: 'sent' } }).join() === '2' && old({}).length === 0
      && (method(html, '_energyRecActions') || '').includes('!!this._recorderState().cloudOn');
  },
  // After a switch (Drive, then Dropbox) the trips the other service has are counted apart and go
  // only if asked; the dialog says new trips go by themselves, and leaving says nothing is deleted.
  'what another service has goes again only if asked': ({ html }) => {
    const app = new Function(`return ({ ${['_cloudOldTrips', '_cloudOldText', '_cloudElsewhereText', '_cloudConnectedNote']
      .map((m) => method(html, m)).join(',\n')} });`)();
    const trips = { trips: [{ start: 1, end: 2 }, { start: 2, end: 3 }, { start: 4, end: 5 }] };
    const st = { cloudOn: true, cloudSince: 8, cloudProvider: 'dropbox', cloudTrips: { 4: 'sent' }, cloudElsewhere: { 1: 'gdrive', 4: 'gdrive' } };
    Object.assign(app, { _recorderState: () => st, _recordings: trips });
    const note = app._cloudConnectedNote(st, 1, 1);
    return app._cloudOldTrips().join() === '2' && app._cloudOldTrips(true).join() === '1,2'
      && note === 'As próximas viagens vão sozinhas. 1 viagem antiga fora da nuvem; 1 já está no Google Drive. Enviar também?'
      && app._cloudConnectedNote(Object.assign({}, st, { cloudAccount: 'conta' }), 0, 0) === 'conta · As próximas viagens vão sozinhas.'
      && app._cloudElsewhereText(Object.assign({}, st, { cloudProvider: 'gdrive' }), 2) === '2 já estão na outra conta'
      && (method(html, '_cloudLeaveFields') || '').includes("consumptionCloudAccount: 'Os vídeos enviados continuam na nuvem'");
  },
  // When the account is full: PARAR unless the driver chose APAGAR ANTIGAS. A trip deleted there to
  // make room reads as not sent, and the count says how many went.
  'a full cloud stops unless told to delete': ({ html }) => {
    const app = new Function(`return ({ ${['_cloudNetFields', '_cloudCountText', '_energyCloudOf']
      .map((m) => method(html, m)).join(',\n')} });`)();
    app.state = {};
    app._cloudAct = () => {};
    const on = (st) => app._cloudNetFields(st).consumptionCloudFulls.filter((c) => c.cls === 'on').map((c) => c.label).join();
    app._recorderState = () => ({ cloudTrips: { 1: 'pruned', 2: 'sent' } });
    return on({}) === 'PARAR' && on({ cloudFullMode: 'prune' }) === 'APAGAR ANTIGAS'
      && app._cloudCountText({ cloudSent: 3, cloudPending: 0, cloudPruned: 2 }) === '3 enviadas · 0 pendentes · 2 apagadas'
      && app._cloudCountText({ cloudSent: 1, cloudPending: 1 }) === '1 enviada · 1 pendente'
      && app._energyCloudOf(1) === '' && app._energyCloudOf(2) === 'sent'
      && html.split('{{ focusedConsumptionCloudFulls }}').length === 2;
  },
  // One place for trips and video: every way in opens the trip manager, and Dados is gone. Consumo
  // only links to it: no recording controls, no delete, no export there.
  'recordings live with the trips, once': ({ html }) =>
    html.includes('desksShowData: (!this._energyRecOn() && (')
    && html.split("_openDesktopStudio('data')").length === 2
    && (method(html, '_openRecordings') || '').includes("focusedCardType: 'consumption', tripMgr: true")
    && html.split('{{ focusedConsumptionRecDel }}').length === 2
    && html.indexOf('{{ focusedConsumptionRecDel }}') > html.indexOf('data-trip-manager="1"')
    && html.includes("typeof xb.exportTripsOf === 'function' && !this._energyRecOn();")
    // CONSUMO opened from the manager goes back to it.
    && (method(html, '_tripMgrToData') || '').includes('tripMgrBack: true'),
  // The timelapse steps its picture in place and stops when the manager closes.
  'the timelapse does not commit': ({ html }) => {
    const play = method(html, '_playTripFrames') || '';
    return play.includes('clearInterval(this._tmTimer)') && !/setState|SetState/.test(play);
  },
  // Half a second a still, but no trip plays longer than a minute; the picture changes at most every 350 ms.
  'the timelapse plays in a minute at most': ({ html }) => {
    const rate = pure(html, '_tripLapseRate');
    const loop = (n) => Math.round(n / rate(n));
    const play = method(html, '_playTripFrames') || '';
    return loop(40) === 20000 && loop(120) === 60000 && loop(720) === 60000 && loop(0) === 0
      && play.includes('this._tripLapseRate(n)') && play.includes('since < SHOW_MS');
  },
  'a sign-in left unfinished is cancelled': ({ html }) =>
    (method(html, '_closeEnergyDrive') || '').includes("this._cloudAct('cancel')"),
};

const MUTANTS = {
  'the timelapse plays in a minute at most': (s) => ({ ...s, html: s.html.replace(
    'return Math.max(1 / 500, (Number(n) || 0) / 60000);', 'return 1 / 500;') }),
  'graph writes do not commit': (s) => ({ ...s, html: s.html.replace(
    '    this._graphLiveAt[key] = Date.now();\n', '    this._graphLiveAt[key] = Date.now();\n    this.setState({ x: 1 });\n') }),
  'live paint path does not commit': (s) => ({ ...s, html: s.html.replace(
    '      this._paintEnergyCards(m);\n', '      this._paintEnergyCards(m);\n      this._uiOnlySetState({ widgetRev: 1 });\n') }),
  'no consumptionRev state': (s) => ({ ...s, html: s.html + '\nthis.setState((s) => ({ consumptionRev: 1 }));' }),
  'paint writes inside the interpolation span': (s) => ({ ...s, html: s.html.replace(
    "      const target = el.querySelector('.sc-interp') || el;\n", '      const target = el;\n') }),
  'fuel defaults to km/L': (s) => ({ ...s, html: s.html.replace(
    "fuel: this._energyFuelUnit === 'l100' ? 'l100' : 'kml',", "fuel: this._energyFuelUnit === 'kml' ? 'kml' : 'l100',") }),
  'derived electric figure is labelled EST': (s) => ({ ...s, html: s.html.replace(" + (nowEv === '—' ? '' : ' · EST'),", ',') }),
  'no descendant span rules on the card': (s) => ({ ...s, html: s.html.replace(
    '.hv-energy-tkv li > small {', '.hv-energy-tkv span, .hv-energy-tkv li > small {') }),
  'rail card has its own native painter': (s) => ({ ...s, java: s.java.replace(
    'case "consumption": drawEnergy(canvas, w, h, accent, muted, strong); break;', '') }),
  'native parses the seven-day bars': (s) => ({ ...s, java: s.java.replace(
    'descriptor.energyBars = parseEnergyBars(raw.optString("energyBars", ""));', '') }),
  'trip map is an image href, not a style': (s) => ({ ...s, html: s.html.replace(
    '<image class="hv-energy-map" href="{{ focusedConsumptionDetailMap }}"',
    '<div class="hv-energy-map" style="background-image:url({{ focusedConsumptionDetailMap }})"') }),
  'map snapshot carries OSM attribution': (s) => ({ ...s, renderer: s.renderer.replace(
    'canvas.drawText(ATTRIBUTION, WIDTH - tw - 5, HEIGHT - 5, text);', '') }),
  'tile requests identify the app': (s) => ({ ...s, renderer: s.renderer.replace(
    'conn.setRequestProperty("User-Agent", USER_AGENT);', '') }),
  'live map does not commit': (s) => ({ ...s, html: s.html.replace(
    '    const schedule = () => { if (!st.raf) st.raf = requestAnimationFrame(render); };',
    '    const schedule = () => { this.setState({ x: 1 }); if (!st.raf) st.raf = requestAnimationFrame(render); };') }),
  'live map carries OSM attribution': (s) => ({ ...s, html: s.html.replace(
    "credit.textContent = '© OpenStreetMap contributors';", "credit.textContent = '';") }),
  'wide widget shows both panes': (s) => ({ ...s, html: s.html.replace(
    "consumptionTripShowData: !!t && (wide || tripView === 'data')", "consumptionTripShowData: !!t && tripView === 'data'") }),
  'no zoom buttons, fit on the full map, tap opens it': (s) => ({ ...s, html: s.html.replace(
    "    followBtn = button(H6_ENERGY_ICONS.fitScreen,",
    "    button(H6_ENERGY_ICONS.add, 'Aproximar', () => zoomAt(1));\n    followBtn = button(H6_ENERGY_ICONS.fitScreen,") }),
  'finishing a trip asks for confirmation': (s) => ({ ...s, html: s.html.replace(
    '    this._uiOnlySetState({ energyFinishConfirm: true });', '    this._confirmFinishEnergyTrip(ev);') }),
  'export runs on its own thread': (s) => ({ ...s, recorder: s.recorder.replace(
    '        exportThread.start();\n', '        runExport(s, only);\n') }),
  'export keeps every sample': (s) => ({ ...s, store: s.store.replace(
    '                    while (c.moveToNext()) {\n                        if (n.points > before)',
    '                    int stride = 2, i = 0;\n                    while (c.moveToNext()) {\n                        if (i++ % stride != 0) continue;\n                        if (n.points > before)') }),
  'a half-written export never looks finished': (s) => ({ ...s, recorder: s.recorder.replace(
    'new java.io.FileOutputStream(files.jsonTmp)', 'new java.io.FileOutputStream(json)') }),
  'export note states what was written and where': (s) => ({ ...s, html: s.html.replace(
    "(trips === 1 ? '1 viagem' : trips + ' viagens')", "(trips === 1 ? '1 viagem' : points + ' viagens')") }),
  'export provider serves only export zips, read-only': (s) => ({ ...s, provider: s.provider.replace(
    'if (!TripExport.isZipName(name) || uri.getPathSegments().size() != 1)', 'if (name == null)') }),
  'bluetooth send only where the head unit has it': (s) => ({ ...s, html: s.html.replace(
    "return st.state === 'done' && st.bluetooth === true &&", "return st.state === 'done' &&") }),
  'one trip or a selection exports only those trips': (s) => ({ ...s, store: s.store.replace(
    'if (only == null || only.contains(c.getLong(0))) starts.add(c.getLong(0));', 'starts.add(c.getLong(0));') }),
  'a selection never carries the all-time totals': (s) => ({ ...s, store: s.store.replace(
    '(only == null ? ",\\"totals\\":" + totalsJson()', '("" == null ? "" : ",\\"totals\\":" + totalsJson()') }),
  'selecting ticks saved trips only': (s) => ({ ...s, html: s.html.replace(
    '    if (live) return;\n    this._uiOnlySetState((st) => {', '    this._uiOnlySetState((st) => {') }),
  'unexported share goes through Impulse, never a shell here': (s) => ({ ...s, hub: s.hub.replace(
    'h.shareFile(caller.get(), component, path)', 'h.shareFile(null, component, path)') }),
  'bluetooth send grants the zip through ClipData': (s) => ({ ...s, provider: s.provider.replace(
    'send.setClipData(ClipData.newRawUri(zipName, uri));\n', '') }),
  'export link answers only on the car’s hotspot': (s) => ({ ...s, link: s.link.replace(
    'new InetSocketAddress(hotspot, 0)', 'new InetSocketAddress(0)') }),
  'QR dialog sits above the settings sheet': (s) => ({ ...s, html: s.html.replace(
    '.hv-energy-confirm.hv-energy-qrdialog { z-index:30; }',
    '.hv-energy-qrdialog { z-index:30; }') }),
  'settings reach the recorder and the export': (s) => ({ ...s, store: s.store.replace(
    '                if (trip == null) continue;\n                putSettings(trip);\n', '                if (trip == null) continue;\n') }),
  'shared map is opt-in and does not commit': (s) => ({ ...s, html: s.html.replace(
    "localStorage.getItem('h6_energy_shared') === '1'", "localStorage.getItem('h6_energy_shared') !== '0'") }),
  'shared map is freed': (s) => ({ ...s, html: s.html.replace(
    'if (m.map) { try { m.map.remove(); } catch (e) {} }\n', '') }),
  'video goes out only when switched on and chosen': (s) => ({ ...s, html: s.html.replace(
    'const video = this._tripGroupOn() && ', 'const video = ') }),
  'closing the code stops the link': (s) => ({ ...s, html: s.html.replace(
    "    try { if (b && typeof b.stopExportLink === 'function') b.stopExportLink(); } catch (e) {}\n", '') }),
  'the cloud copy is asked for, trip by trip': (s) => ({ ...s, html: s.html.replace(
    'return this._tripGroupOn() && !!b && typeof b.sendTripsToCloud', 'return !!b && typeof b.sendTripsToCloud') }),
  'sending needs a connected account': (s) => ({ ...s, html: s.html.replace(
    'this._energyCanCloud() && !!this._recorderState().cloudOn,', 'this._energyCanCloud(),') }),
  'what another service has goes again only if asked': (s) => ({ ...s, html: s.html.replace(
    "const there = also ? {} : st.cloudElsewhere || {};", 'const there = {};') }),
  'a full cloud stops unless told to delete': (s) => ({ ...s, html: s.html.replace(
    "cls: st.cloudFullMode !== 'prune' ? 'on' : ''", "cls: st.cloudFullMode !== 'stop' ? 'on' : ''") }),
  'recordings live with the trips, once': (s) => ({ ...s, html: s.html.replace(
    'desksShowData: (!this._energyRecOn() && (', 'desksShowData: ((') }),
  'the timelapse does not commit': (s) => ({ ...s, html: s.html.replace(
    '      next.src = set.frames[i];', '      this._uiOnlySetState({ recRev: i });') }),
  'a sign-in left unfinished is cancelled': (s) => ({ ...s, html: s.html.replace(
    "this._cloudAct('cancel');\n    this._uiOnly", 'this._uiOnly') }),
};

const changed = (a, b) => Object.keys(a).some((k) => a[k] !== b[k]);

// The recorder half of the settings check bites on its own.
assert.ok(!CHECKS['settings reach the recorder and the export']({ ...SOURCE,
  recorder: SOURCE.recorder.replace(', TripSetting.KEY_SOC_TARGET', '') }), 'a setting the recorder does not hear');

for (const [name, check] of Object.entries(CHECKS)) {
  assert.ok(check(SOURCE), `energy contract: ${name}`);
  const mutate = MUTANTS[name];
  assert.ok(mutate, `negative control missing for: ${name}`);
  const broken = mutate(SOURCE);
  assert.ok(changed(SOURCE, broken), `negative control did not change the source: ${name}`);
  assert.ok(!check(broken), `negative control still passes (check does not bite): ${name}`);
}

console.log(`energy (consumption) card contracts: ok (${Object.keys(CHECKS).length} checks, each negative-controlled)`);
