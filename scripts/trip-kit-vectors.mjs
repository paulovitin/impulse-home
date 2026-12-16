/*
 * The cases tripKit.js and its native twin TripKit.java are both held to
 * (scripts/fixtures/trip-kit-vectors.json): inputs, and the outputs tripKit.js gives for them.
 * test-trip-kit.mjs checks the file is what tripKit.js gives today; TripKitTest checks the Java
 * gives the same. After a deliberate change to tripKit.js, rewrite the file:
 *   node scripts/trip-kit-vectors.mjs --write
 * JSON has no NaN or Infinity: they are written as the strings "NaN", "Infinity", "-Infinity".
 */
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
export const VECTORS = resolve(root, 'scripts/fixtures/trip-kit-vectors.json');

const H = 3600000;
const T0 = Date.UTC(2026, 11, 5, 14, 20, 35);
const trip = { startMs: T0, endMs: T0 + 2.43 * H, km: 142.3, kmIntegrated: 141.9, driveMs: 2 * H, idleMs: 0.43 * H, fuelL: 6.1, kwhOut: 9.4, kwhIn: 2.2, evKm: 41, maxKmh: 121 };
// [t, lat, lon, alt, kmh, kw, fuelMode, fuelRate, ice, km], one every 5 s for 4 minutes.
const points = [];
for (let i = 0; i <= 240; i += 5) points.push([T0 + i * 1000, Math.round((-22.9 - i * 1e-4) * 1e5) / 1e5, -43.1, Math.round((10 + i / 60) * 100) / 100, 40 + (i % 30), i % 50 === 0 ? -3 : 12, 1, 6.5, 0, Math.round(i * 11) / 1000]);
const clip = { start: T0 + 120000, end: T0 + 180000, series: {
  spd: { t: [T0 + 120000, T0 + 120500, T0 + 150000, T0 + 200000], v: [77, 78, 80, 99] },
  hvA: { t: [T0 + 120000, T0 + 160000], v: [20, -10] },
  hvV: { t: [T0 + 120000], v: [400] },
  soc: { t: [T0 + 120000, T0 + 179000], v: [61, 60.5] },
} };
// [lat, lon, kmh, kw, fuelMode, fuelRate, alt, t, road]
const route = [];
for (let i = 0; i < 44; i++) {
  route.push([Math.round((-22.9 - i * 1e-3) * 1e4) / 1e4, -43.1, (i * 7) % 130, i % 9 === 0 ? -5 : (i % 13 === 0 ? null : (i * 3) % 60), i % 11 === 0 ? 4 : (i % 7 === 0 ? 0 : 1), Math.round((i * 1.3) % 15 * 10) / 10, i % 17 === 0 ? null : 100 + i, T0 + i * 1000, i % 20 < 10 ? 0 : 1]);
}
route.splice(22, 0, [null, null]);
const flat = route.map((p) => (p[0] == null ? p : p.slice(0, 6).concat([50, p[7], null])));
const shortRoute = [[-22.9, -43.1, 50, 10, 1, 7, 12, T0, 0], [-22.91, -43.1, 90, 20, 1, 5, 30, T0 + 60000, 1], [-22.92, -43.1, 60, null, 4, null, null, null, 1]];

/** Every case: the function, its arguments as the Java test reads them, and tripKit.js's answer. */
export function build(K) {
  const cases = [];
  const add = (fn, args, out) => cases.push({ fn, args, out });

  for (const t of [trip, { km: 0.3, fuelL: 0.1 }, { km: 12, kwhOut: 1, kwhIn: 3 }, {}]) {
    for (const [pf, pk] of [[6.29, 0.9], [6.29, NaN], [NaN, 0.9], [NaN, NaN]]) add('cost', [t, pf, pk], K.cost(t, pf, pk));
    add('kmPerL', [t], K.kmPerL(t));
  }
  add('kmPerL', [{ km: 3, fuelL: 0.04 }], K.kmPerL({ km: 3, fuelL: 0.04 }));
  for (const t of [trip, Object.assign({}, trip, { evShare: 0.5, kwhPer100Km: 11.1 }), { km: 0.2, driveMs: 0 }, { km: '5', kmIntegrated: null, driveMs: 600000 }]) {
    for (const [pf, pk] of [[6.29, 0.9], [NaN, NaN]]) add('kpis', [t, pf, pk], K.kpis(t, { fuel: pf, kwh: pk }));
  }

  // The inputs read more than once, written once; a case names the one it reads.
  const inputs = { trip, points, few: points.slice(0, 4), route, flat, shortRoute, empty: [] };
  add('inputs', [], inputs);
  const models = [
    ['trip', 'points', 'empty', [clip]],
    ['trip', 'empty', 'shortRoute', []],
    ['trip', 'points', 'empty', [{ start: T0 - 30000, end: T0 + 30000, series: {} }, { start: T0 + 5 * H, end: T0 + 6 * H, series: {} }]],
    [{}, 'few', 'empty', [{ start: T0 + 5000, end: T0 + 3000, series: { spd: { t: [T0 + 4000], v: [1] } } }]],
    ['trip', 'points', 'empty', [{ start: T0 + 10000, end: T0 + 20000, series: { kw: { t: [], v: [] }, hvA: { t: [T0 + 10000], v: [5] }, hvV: { t: [T0 + 10000], v: [300] } } }]],
  ];
  const named = (x) => (typeof x === 'string' ? inputs[x] : x);
  models.forEach((args, k) => {
    const src = { trip: named(args[0]), points: named(args[1]), route: named(args[2]), clips: args[3] };
    const m = K.model(src);
    add('model', args, m);
    // The model is the k-th 'model' case's, not repeated here.
    for (const ms of [T0 - 1000, T0 + 119000, T0 + 125000, T0 + 150200, T0 + 165000, T0 + 181000, T0 + 300000]) {
      add('sample', [k, ms], { sample: K.sample(m, ms), hasVideo: K.hasVideo(m, ms) });
    }
  });

  const units = [[false, false], [true, false], [false, true], [true, true]];
  const asUnits = ([per100, byKm]) => ({ fuel: per100 ? 'l100' : 'kml', ev: byKm ? 'kmkwh' : 'kwh100' });
  for (const metric of ['speed', 'ev', 'fuel', 'alt', 'road']) {
    // Only fuel and electric have units.
    for (const u of metric === 'ev' || metric === 'fuel' ? units : units.slice(0, 1)) add('routeSegments', ['route', metric, u[0], u[1]], K.routeSegments(route, metric, asUnits(u)));
    add('routeSegments', ['empty', metric, false, false], K.routeSegments([], metric, null));
    add('routeSegments', ['flat', metric, false, false], K.routeSegments(flat, metric, null));
  }

  const raws = ['{1.0,6.5}', '{4,0.8}', '{1,-1}', '{1,99.9}', '{1,100}', '7.5', '-1', '0', '140', '-22', '', null, ' 12 ', 'x', '5d'];
  for (const def of K.CHART_LINES) {
    for (const raw of raws) add('chartValue', [def.id, raw], K.chartValue(def, raw));
  }
  const textSeries = [{ t: [1, 2], v: ['-1', '-1'] }, { t: [1], v: ['0'] }, { t: [0, 5, 9], v: ['{1.0,6.5}', '{4,0.8}', '30'] }, { t: [], v: [] }];
  for (const def of K.CHART_LINES) for (const s of textSeries) add('chartSeries', [def.id, s], K.chartSeries(def, s));
  for (const [id, v] of [['kw', [-23, 3.5, 41]], ['soc', [97, 93, NaN]], ['spd', [0, 77]], ['spd', []], ['fuel', [100]], ['rpm', [1500, 1500]], ['cons', [NaN]], ['kw', [5, 5]]]) {
    add('chartScale', [id, v], K.chartScale(K.chartLine(id), { v }));
  }
  for (const s of [{ t: [0, 60000, 660000, 720000], v: [60, 60, 60, 0] }, { t: [0, 1000, 1000, 2000], v: [NaN, -5, 30, 30] }]) add('odometer', [s], K.odometer(s));
  for (const def of K.CHART_LINES) {
    for (const [v, lo, hi] of [[10, 0, 120], [110, 0, 120], [-5, -30, 50], [2, -30, 50], [50, -30, 50], [NaN, 0, 1], [5, 5, 5], [200, 0, 100]]) {
      add('rampColor', [def.id, v, lo, hi], K.rampColor(def, v, { lo, hi }));
    }
  }
  const places = [{ t: 0, lon: 1, lat: 1 }, { t: 1000, lon: 2, lat: 1 }, { t: 2000, lon: 3, lat: 1 }, { t: 3000, lon: 4, lat: 1 }];
  add('routeColors', [places, 'spd', { t: [0, 2000], v: [10, 110] }, 0, 120], K.routeColors(places, K.chartLine('spd'), { t: [0, 2000], v: [10, 110] }, { lo: 0, hi: 120 }));
  add('routeColors', [places, 'kw', { t: [], v: [] }, -30, 50], K.routeColors(places, K.chartLine('kw'), { t: [], v: [] }, { lo: -30, hi: 50 }));

  const drive = { spd: { t: [0], v: ['50'] }, kw: { t: [0], v: ['10'] } };
  const withFuel = (v) => Object.assign({ fuelI: { t: [0], v: [v] } }, drive);
  const nows = [
    withFuel('{1.0,6.5}'), withFuel('{4.0,1.9}'), withFuel('{1.0,0.0}'), withFuel('{4.0,29.9}'), withFuel('{1,61}'), withFuel('7'), withFuel('{2.6,5}'),
    { spd: { t: [0], v: ['50'] }, kw: { t: [0], v: ['-5'] } },
    { spd: drive.spd, kw: { t: [0, 18000, 19000], v: ['10', '60', '60'] } },
    { spd: { t: [0], v: ['0'] }, kw: { t: [0], v: ['1'] } },
    { spd: { t: [0, 15000], v: ['40', 'x'] }, kw: { t: [0], v: ['8'] } },
    {},
  ];
  for (const d of nows) for (const ms of [5000, 20000]) add('consumptionNow', [d, ms], K.consumptionNow(d, ms));

  for (const raw of ['110', '0', '-1', '1022.5', '1023', '2047', '65535', null, '', ' ', 'x']) add('rangeKm', [raw], K.rangeKm(raw));
  for (const raw of ['2', '3', '4', '0', '2.0', '7', '', null, 'x']) add('gearLabel', [raw], K.gearLabel(raw));
  for (const raw of ['12|ev', '0|regen', '1|ice', '3|hev', '3|hybrid', '3|', 'ev', '', null, '1|ev|x']) add('flowLabel', [raw], K.flowLabel(raw));
  for (const raw of ['1', '0', '', null, ' ', '0.0', 'on', '2']) add('lampOn', [raw], K.lampOn(raw));

  const clips = [
    clip.series,
    { hvA: { t: [0, 1000, 2000], v: ['10', 'x', '-30.04'] }, hvV: { t: [500], v: ['380'] } },
    { hvA: { t: [0], v: ['10'] } },
    { hvA: { t: [0, 2000], v: ['10', '20'] }, hvV: { t: [0], v: ['400'] }, kw: { t: [1000, 2000, 3000], v: ['1', '2', '3'] } },
    { kw: { t: [1000], v: ['1.5'] } },
  ];
  for (const s of clips) add('clipKw', [s], { clipKw: K.clipKw(s), playerKw: K.playerKw(s) || null });

  return cases;
}

/** JSON with NaN and the infinities as strings, undefined as null, and one case per line. */
export function encode(cases) {
  const json = (v) => JSON.stringify(v, (k, x) => {
    if (typeof x === 'number' && !Number.isFinite(x)) return Number.isNaN(x) ? 'NaN' : (x > 0 ? 'Infinity' : '-Infinity');
    return x === undefined ? null : x;
  });
  return '[\n' + cases.map(json).join(',\n') + '\n]\n';
}

if (process.argv.includes('--write')) {
  const src = readFileSync(resolve(root, 'tripKit.js'), 'utf8');
  // eslint-disable-next-line no-new-func
  const w = {}; new Function('window', 'module', 'self', src)(w, undefined, undefined);
  const cases = build(w.TripKit);
  writeFileSync(VECTORS, encode(cases));
  console.log(`wrote ${cases.length} cases to ${VECTORS}`);
}
