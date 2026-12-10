/*
 * tripKit.js: the shared trip model, KPIs and route bands (docs/features/trips-and-recordings.md,
 * "Shared pieces"). Runs the file as the car does (a classic script, no transform), holds the
 * route bands to ENERGIA's own _energyRouteSegments until ENERGIA reads them from here, and
 * proves the ENERGIA sums now come from TripKit.
 */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const KIT_SRC = readFileSync(resolve(root, 'tripKit.js'), 'utf8');
const HTML = readFileSync(resolve(root, 'index.html'), 'utf8').replace(/\r\n/g, '\n');

// As the page loads it: a classic script that sets window.TripKit (no module object in scope).
// eslint-disable-next-line no-new-func
const loadKit = (src) => { const w = {}; new Function('window', 'module', 'self', src)(w, undefined, undefined); return w.TripKit; };
const K = loadKit(KIT_SRC);
assert.ok(K && typeof K.model === 'function', 'tripKit.js sets window.TripKit');

// Chrome 69 parses the file as-is (prepare-android-www copies it untransformed).
for (const [re, what] of [[/\?\./, 'optional chaining'], [/\?\?/, 'nullish coalescing'], [/\bglobalThis\b/, 'globalThis'], [/class\s+\w/, 'classes']]) {
  assert.ok(!re.test(KIT_SRC.replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '')), `tripKit.js must not use ${what}`);
}

function methodText(html, name) {
  const start = html.indexOf(`  ${name}(`);
  if (start < 0) throw new Error(`missing ${name}()`);
  const brace = html.indexOf('{', start);
  let depth = 0;
  for (let i = brace; i < html.length; i++) {
    if (html[i] === '{') depth++;
    if (html[i] === '}' && --depth === 0) return html.slice(start, i + 1).trim();
  }
  throw new Error(`unterminated ${name}()`);
}
// eslint-disable-next-line no-new-func
const lift = (name) => new Function(`return function ${methodText(HTML, name)}`)();

const H = 3600000;
const T0 = Date.UTC(2026, 11, 5, 14, 20, 35);
const trip = { startMs: T0, endMs: T0 + 2.43 * H, km: 142.3, kmIntegrated: 141.9, driveMs: 2 * H, idleMs: 0.43 * H, fuelL: 6.1, kwhOut: 9.4, kwhIn: 2.2, evKm: 41, maxKmh: 121 };

let ran = 0;
const check = (name, fn) => { fn(); ran++; console.log('ok -', name); };

check('KPIs: km/L over the whole trip, cost split, EV share and average speed', () => {
  const k = K.kpis(trip, { fuel: 6.29, kwh: 0.9 });
  assert.equal(k.km, 142.3);
  assert.equal(k.durationMs, 2.43 * H);
  assert.ok(Math.abs(k.kmPerL - 142.3 / 6.1) < 1e-9);
  assert.ok(Math.abs(k.lPer100 - 6.1 * 100 / 142.3) < 1e-9);
  assert.ok(Math.abs(k.avgKmh - 141.9 / 2) < 1e-9, 'average uses the integrated distance');
  assert.ok(Math.abs(k.evShare - 41 / 142.3) < 1e-9);
  assert.ok(Math.abs(k.kwhPer100 - 7.2 * 100 / 142.3) < 1e-9);
  assert.ok(Math.abs(k.cost.fuel - 6.1 * 6.29) < 1e-9);
  assert.ok(Math.abs(k.cost.ev - 7.2 * 0.9) < 1e-9);
  assert.ok(Math.abs(k.cost.perKm - (6.1 * 6.29 + 7.2 * 0.9) / 142.3) < 1e-9);
  assert.equal(K.kpis(Object.assign({}, trip, { evShare: 0.5 }), {}).evShare, 0.5, 'the recorder\'s own share wins');
});

check('KPIs: no price is no cost; one price missing is NaN for its part, 0 in the total', () => {
  assert.equal(K.kpis(trip, {}).cost, null);
  const c = K.cost(trip, 6.29, NaN);
  assert.ok(Number.isNaN(c.ev));
  assert.ok(Math.abs(c.total - 6.1 * 6.29) < 1e-9);
  assert.ok(Number.isNaN(K.cost({ km: 0.3, fuelL: 0.1 }, 6, 1).perKm), 'no per-km under 0.5 km');
  assert.ok(Number.isNaN(K.kmPerL({ km: 3, fuelL: 0.04 })), 'no km/L under 0.05 L');
});

check('ENERGIA reads its cost and total km/L from TripKit', () => {
  globalThis.TripKit = K;
  try {
    const self = { _energyPriceAt: (kind) => (kind === 'fuel' ? 6.29 : 0.9), _energyFuelBasis: () => 'total' };
    const cost = lift('_energyTripCost').call(self, trip);
    assert.deepEqual(cost, K.cost(trip, 6.29, 0.9));
    assert.equal(lift('_energyTripKmPerL').call(self, trip), K.kmPerL(trip));
    assert.ok(/TripKit\.cost\(/.test(methodText(HTML, '_energyTripCost')), 'no second copy of the sum');
    assert.ok(/<script src="\.\/tripKit\.js"><\/script>/.test(HTML), 'the page loads tripKit.js');
    assert.ok(HTML.indexOf('tripKit.js') < HTML.indexOf('<script type="text/x-dc"'), 'before the component script');
  } finally {
    delete globalThis.TripKit;
  }
});

// [t, lat, lon, alt, kmh, kw, fuelMode, fuelRate, ice, km]
const points = [];
for (let i = 0; i <= 600; i++) points.push([T0 + i * 1000, -22.9 - i * 1e-4, -43.1, 10 + i / 60, 40 + (i % 30), i % 50 === 0 ? -3 : 12, 1, 6.5, 0, i * 0.011]);

check('model: per-second points are the base; a clip replaces them inside its video only', () => {
  const clip = { start: T0 + 120000, end: T0 + 180000, series: {
    spd: { t: [T0 + 120000, T0 + 120500, T0 + 150000, T0 + 200000], v: [77, 78, 80, 99] },
    hvA: { t: [T0 + 120000, T0 + 160000], v: [20, -10] },
    hvV: { t: [T0 + 120000], v: [400] },
    soc: { t: [T0 + 120000, T0 + 179000], v: [61, 60.5] },
  } };
  const m = K.model({ trip, points, clips: [clip] });
  assert.equal(m.source.kmh, 'points+clip');
  assert.equal(m.source.fuelRate, 'points', 'no fuel rate in clips: the points stay');
  assert.equal(m.source.soc, 'clip');
  assert.equal(m.source.rpm, '');
  const kmh = m.channels.kmh;
  for (let i = 1; i < kmh.t.length; i++) assert.ok(kmh.t[i] > kmh.t[i - 1], 'kmh stays sorted, no duplicates');
  assert.equal(K.valueAt(kmh, T0 + 150200), 80, 'inside the clip: its own reading');
  assert.equal(K.valueAt(kmh, T0 + 119000), 40 + (119 % 30), 'before the clip: the points');
  assert.equal(K.valueAt(kmh, T0 + 181000), 40 + (181 % 30), 'after the clip: the points');
  assert.ok(kmh.v.indexOf(99) < 0, 'a clip reading past its own end is dropped');
  assert.equal(K.valueAt(m.channels.kw, T0 + 125000), 8, 'battery kW from current x voltage');
  assert.equal(K.valueAt(m.channels.kw, T0 + 165000), -4, 'regen is negative');
  assert.deepEqual(m.video, [[T0 + 120000, T0 + 180000]]);
  assert.ok(K.hasVideo(m, T0 + 150000) && !K.hasVideo(m, T0 + 180000) && !K.hasVideo(m, T0 + 60000));
  const s = K.sample(m, T0 + 300000);
  assert.equal(s.fuelRate, 6.5);
  assert.equal(s.km, 300 * 0.011);
});

check('model: an old trip with no points left reads its compact route', () => {
  // [lat, lon, kmh, kw, fuelMode, fuelRate, alt, t, road]
  const route = [[-22.9, -43.1, 50, 10, 1, 7, 12, T0, 0], [-22.91, -43.1, 90, 20, 1, 5, 30, T0 + 60000, 1], [-22.92, -43.1, 60, null, 4, null, null, null, 1]];
  const m = K.model({ trip, route });
  assert.equal(m.source.kmh, 'route');
  assert.deepEqual(m.channels.kmh.t, [T0, T0 + 60000], 'a route row with no time is not placed on the timeline');
  assert.deepEqual(m.channels.alt.v, [12, 30]);
  assert.equal(m.channels.km.t.length, 0, 'a route has no odometer column');
  assert.deepEqual(m.video, []);
});

check('model: a clip past the trip ends is clipped to the trip', () => {
  const m = K.model({ trip, points, clips: [{ start: T0 - 30000, end: T0 + 30000, series: {} }, { start: T0 + 5 * H, end: T0 + 6 * H, series: {} }] });
  assert.deepEqual(m.video, [[T0, T0 + 30000]]);
});

check('route bands match ENERGIA\'s _energyRouteSegments for every metric and unit', () => {
  const old = lift('_energyRouteSegments');
  const route = [];
  for (let i = 0; i < 80; i++) {
    route.push([-22.9 - i * 1e-3, -43.1, (i * 7) % 130, i % 9 === 0 ? -5 : (i % 13 === 0 ? null : (i * 3) % 60), i % 11 === 0 ? 4 : (i % 7 === 0 ? 0 : 1), (i * 1.3) % 15, i % 17 === 0 ? null : 100 + i, T0 + i * 1000, i % 20 < 10 ? 0 : 1]);
  }
  route.splice(40, 0, [null, null]);
  const units = [null, { fuel: 'kml', ev: 'kwh100' }, { fuel: 'l100', ev: 'kmkwh' }];
  for (const metric of ['speed', 'ev', 'fuel', 'alt', 'road']) {
    for (const u of units) {
      assert.deepEqual(K.routeSegments(route, metric, u), old.call({}, route, metric, u), `${metric} ${JSON.stringify(u)}`);
    }
    assert.deepEqual(K.routeSegments([], metric, null), old.call({}, [], metric, null), `${metric} empty`);
  }
  const flat = route.map((p) => (p[0] == null ? p : p.slice(0, 6).concat([50, p[7], null])));
  assert.deepEqual(K.routeSegments(flat, 'alt', null), old.call({}, flat, 'alt', null), 'flat altitude');
  assert.deepEqual(K.routeSegments(flat, 'road', null), old.call({}, flat, 'road', null), 'no road class');
});

// Mutants: each must be caught by the checks above.
const MUTANTS = [
  ['fuelL >= 0.05 && Number(t.km) > 0 ? Number(t.km) / fuelL', 'fuelL >= 0.05 && Number(t.km) > 0 ? Number(t.km) / (fuelL + 1)'],
  ["if (s.t[i] > c.end)", "if (s.t[i] >= c.start)"],
  ["if (t >= c.start && t <= c.end && isFinite(v))", "if (isFinite(v))"],
  ['return v < 10 ? \'b1\'', 'return v < 12 ? \'b1\''],
  ['km >= 0.5 ? (fuel + ev) / km : NaN', 'km > 0 ? (fuel + ev) / km : NaN'],
];
for (const [from, to] of MUTANTS) {
  assert.ok(KIT_SRC.includes(from), `mutant anchor present: ${from}`);
  const M = loadKit(KIT_SRC.replace(from, to));
  let caught = false;
  try {
    assert.ok(Math.abs(M.kmPerL(trip) - 142.3 / 6.1) < 1e-9);
    assert.ok(Number.isNaN(M.cost({ km: 0.3, fuelL: 0.1 }, 6, 1).perKm));
    const clip = { start: T0 + 120000, end: T0 + 180000, series: { spd: { t: [T0 + 120000, T0 + 200000], v: [77, 99] } } };
    const m = M.model({ trip, points, clips: [clip] });
    assert.equal(K.valueAt(m.channels.kmh, T0 + 119000), 40 + (119 % 30));
    assert.ok(m.channels.kmh.v.indexOf(99) < 0);
    const kt = m.channels.kmh.t;
    for (let i = 1; i < kt.length; i++) assert.ok(kt[i] > kt[i - 1]);
    assert.equal(K.valueAt(m.channels.kmh, T0 + 150000), 77);
    const r = [[-22.9, -43.1, 50, 5.5, 1, 5, 0, T0], [-22.91, -43.1, 50, 5.5, 1, 5, 0, T0 + 1]];
    assert.equal(M.routeSegments(r, 'ev', null).segments[0].cls, 'b2');
  } catch (e) {
    caught = true;
  }
  assert.ok(caught, `mutant survived: ${to}`);
}
console.log(`ok - ${MUTANTS.length} mutants caught`);
console.log(`${ran} checks passed`);
