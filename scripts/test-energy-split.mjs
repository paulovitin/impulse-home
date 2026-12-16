/*
 * Behavioural test for the city / road screens' pure logic (index.html):
 * _energySplit (its figures are TripKit.citySplit, shared with the PC trip viewer),
 * _energySpeedBars, and the "road" mode of _energyRouteSegments and _energyGraph.
 * Lift the methods out, run fixtures, then prove every mutant, in either file, is caught. The class itself is the recorder's (RoadClassifier, JVM-tested).
 */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const SOURCE = readFileSync(resolve(root, 'index.html'), 'utf8').replace(/\r\n/g, '\n');
const KIT = readFileSync(resolve(root, 'tripKit.js'), 'utf8').replace(/\r\n/g, '\n');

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

function load(html, kit = KIT) {
  const w = {};
  // eslint-disable-next-line no-new-func
  new Function('window', 'module', 'self', kit)(w);
  const self = {
    _energyTripKmPerL: (t) => (t.fuelL >= 0.05 ? t.km / t.fuelL : NaN),
    _energyFuelText: (v) => v.toFixed(1),
    _energyEvText: (v) => v.toFixed(1),
    _energyFuelUnitLabel: () => 'km/L',
    _energyEvUnitLabel: () => 'kWh/100',
  };
  for (const name of ['_energySplit', '_energySpeedBars', '_energyRouteSegments', '_energyGraph', '_energyViaFields']) {
    // eslint-disable-next-line no-new-func
    self[name] = new Function('TripKit', `return function ${methodText(html, name)}`)(w.TripKit);
  }
  return self;
}

const KML = { fuel: 'kml', ev: 'kwh100' };
const bucket = (km, fuelL, evKm = 0, iceKm = km) => ({ km, fuelL, kwhOut: km * 0.2, kwhIn: km * 0.05, evKm, iceKm });

const SCENARIOS = {
  'shares are of the split distance, each class with its own economy and EV share': (e) => {
    const s = e._energySplit(bucket(6, 0.6, 3, 3), bucket(14, 0.7), KML);
    assert.equal(s.city.pct, 30);
    assert.equal(s.road.pct, 70);
    assert.equal(s.city.fuel, '10.0 km/L');
    assert.equal(s.road.fuel, '20.0 km/L');
    assert.equal(s.city.evPct, 50);
    assert.equal(s.city.ev, '15.0 kWh/100');
    assert.match(s.bar, /0 30%/);
    assert.match(s.insight, /50% menor na estrada/);
  },
  'under 2 km a class has no economy and no insight': (e) => {
    const s = e._energySplit(bucket(1.9, 0.3), bucket(14, 0.7), KML);
    assert.equal(s.city.fuel, 'poucos dados');
    assert.equal(s.city.ev, 'poucos dados');
    assert.equal(s.insight, '');
  },
  'a small difference says nothing, and no buckets means no split': (e) => {
    assert.equal(e._energySplit(bucket(10, 0.52), bucket(10, 0.5), KML).insight, '');
    assert.equal(e._energySplit(null, null, KML), null);
  },
  'speed bars follow the chosen unit and leave thin bands empty': (e) => {
    const bins = [bucket(1, 0.1), bucket(10, 1), bucket(10, 0.5)];
    const kml = e._energySpeedBars(bins, 'fuel', KML);
    assert.deepEqual(kml.map((b) => b.val), ['', '10.0', '20.0']);
    assert.equal(kml[2].fuelStyle, 'height:100.0%');
    assert.deepEqual(e._energySpeedBars(bins, 'fuel', { fuel: 'l100' }).map((b) => b.val), ['', '10.0', '5.0']);
    const ev = e._energySpeedBars(bins, 'ev', KML);
    assert.equal(ev[1].val, '15.0');
    assert.equal(ev[1].fuelStyle, 'height:0%');
  },
  'the route is coloured by the recorded class, and says when there is none': (e) => {
    const p = (i, road) => [-22.9 - i * 0.001, -43.1, 50, 0, 0, 0, null, i, road];
    const r = e._energyRouteSegments([p(0, 0), p(1, 0), p(2, 1), p(3, 1)], 'road', KML);
    assert.deepEqual(r.segments.map((s) => s.cls), ['b1', 'b3']);
    assert.deepEqual(r.legend.map((l) => l.label), ['CIDADE', 'ESTRADA']);
    const old = e._energyRouteSegments([p(0).slice(0, 8), p(1).slice(0, 8)], 'road', KML);
    assert.deepEqual(old.segments.map((s) => s.cls), ['none']);
    assert.deepEqual(old.legend.map((l) => l.label), ['sem dados de via']);
  },
  'the graph shades only the road stretch': (e) => {
    const series = Array.from({ length: 400 }, (_, i) => [i, 60, 0, 0, 0, null, i >= 200 && i < 300 ? 1 : 0]);
    const g = e._energyGraph(series, 'road', KML);
    assert.equal(g.area.split('M').length - 1, 1);
    const xs = [...g.area.matchAll(/([\d.]+),/g)].map((m) => Number(m[1]));
    assert.ok(Math.min(...xs) > 495 && Math.max(...xs) < 755, `shade spans ${Math.min(...xs)}..${Math.max(...xs)}`);
    assert.ok(g.line.length > g.area.length);
  },
  'the chip is what the recorder says, the bar the share of the trip shown': (e) => {
    const trip = { city: bucket(6, 0.6), road: bucket(14, 0.7) };
    const v = e._energyViaFields(trip, { roadNow: 'road' }, KML);
    assert.equal(v.roadChip, 'ESTRADA');
    assert.equal(v.roadChipClass, '');
    assert.equal(v.splitCityW, '30%');
    assert.equal(v.splitCityPct, 30);
    // Parked on the last trip: its share, no chip. No split: nothing, and the rail gets -1.
    assert.equal(e._energyViaFields(trip, null, KML).roadChipClass, 'off');
    assert.equal(e._energyViaFields({}, { roadNow: '' }, KML).splitClass, 'off');
    assert.equal(e._energyViaFields(null, null, KML).splitCityPct, -1);
  },
};

const MUTANTS = {
  'chip while standing': ["roadChipClass: now === 'road' || now === 'city' ? '' : 'off',", "roadChipClass: '',"],
  'a missing split reads as all road': ['splitCityPct: has ? split.city.pct : -1,', 'splitCityPct: has ? split.city.pct : 0,'],
  'share of the wrong class': ["background:linear-gradient(90deg,#9ccc3d 0 ' + cut", "background:linear-gradient(90deg,#9ccc3d 0 ' + 50"],
  'economy from any distance': ['var enough = km >= 2;', 'var enough = km > 0;'],
  'insight for any difference': ['Math.abs(diff) >= 0.08', 'Math.abs(diff) >= 0'],
  'speed bars from any distance': ['if (km < 2) return NaN;', 'if (km <= 0) return NaN;'],
  'unknown class painted as city': ["band = (p) => (p[8] == null ? 'none'", "band = (p) => (p[8] == null ? 'b1'"],
  'whole graph shaded': ["if (metric !== 'road') area += under(run);", 'area += under(run);'],
};

const failures = (html, kit) => Object.entries(SCENARIOS).filter(([, run]) => {
  try { run(load(html, kit)); return false; } catch { return true; }
});

for (const [name, run] of Object.entries(SCENARIOS)) {
  run(load(SOURCE));
  console.log(`ok  ${name}`);
}
for (const [name, [from, to]] of Object.entries(MUTANTS)) {
  const inKit = KIT.includes(from);
  assert.ok(inKit || SOURCE.includes(from), `mutant "${name}" no longer applies`);
  const left = failures(inKit ? SOURCE : SOURCE.replace(from, to), inKit ? KIT.replace(from, to) : KIT);
  assert.ok(left.length > 0, `mutant "${name}" survived`);
  console.log(`ok  caught: ${name}`);
}
