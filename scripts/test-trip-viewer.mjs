/*
 * The trip viewer (docs/features/trip-viewer.md): the telemetry readers it shares with the car
 * through tripKit.js, the car's player reading the same helpers, the trip figures (VIAGENS → DADOS)
 * and their icons shared the same way, the one-file build, and the trip
 * box of a trip's MP4 read back the way the page reads it. Each check is negative-controlled.
 */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gzipSync } from 'node:zlib';
import { buildTripViewer } from './build-trip-viewer.mjs';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const KIT_SRC = readFileSync(resolve(root, 'tripKit.js'), 'utf8');
const HTML = readFileSync(resolve(root, 'index.html'), 'utf8');
const PAGE = readFileSync(resolve(root, 'trip-viewer', 'viagens.html'), 'utf8');
// eslint-disable-next-line no-new-func
const loadKit = (src) => { const w = {}; new Function('window', 'module', 'self', src)(w, undefined, undefined); return w.TripKit; };

const T0 = 1796730185000;
const TLM = [
  'H6TLM 1 ' + (T0 + 445) + ' cam-20261208-084305.mp4',
  '#k spd car.basic.car_speed',
  '0 spd 10',
  '0 nav {"v":1}',
  '0 L.fuel_low 1',
  '500 spd 10',
  '500 spd 20',
  '1000 gear 2',
  '58000 spd 30',
  '5000 spd 99',
].join('\n');

const CHECKS = {
  'a clip log lands on the timeline as the car reads it': (K) => {
    const d = K.addTlm({}, TLM, 60000, T0, 60000);
    // Shifted by the header's 445 ms, repeated values and skipped ids dropped, nothing after the end.
    assert.deepEqual(d.spd, { t: [60445, 61445, 120445], v: ['10', '20', '30'] });
    assert.deepEqual(d.gear, { t: [62445], v: ['2'] });
    assert.equal(d.nav, undefined);
    assert.equal(d['L.fuel_low'], undefined);
    assert.deepEqual(K.addTlm({}, 'not telemetry\n0 spd 1', 0, T0, 1000), {});
  },
  'the trip samples fill the gaps between clips only': (K) => {
    const pts = [[T0, -22.9, -43.1, 5, 40, 3.2, 1, 6.5, 0, 1], [T0 + 30000, -22.91, -43.11, 5, 50, -1, 4, 0.8, 0, 2], [T0 + 64000, -22.95, -43.15, 5, 88, 9, 1, 9, 0, 2.5], [T0 + 70000, -22.92, -43.12, 5, 60, 2, 1, 7, 0, 3]];
    const d = K.addTripPoints({ spd: { t: [65000], v: ['77'] } }, pts, T0, 100000, [[60000, 69000]]);
    // 64 s is inside the clip's video: the clip's own 77 stays, the sample's 88 does not.
    assert.deepEqual(d.spd, { t: [0, 30000, 65000, 70000], v: ['40', '50', '77', '60'] });
    assert.deepEqual(d.fuelI.v, ['{1,6.5}', '{4,0.8}', '{1,7}']);
    assert.equal(d.lat.v[0], '-22.900000');
  },
  'the panel reads gear, mode, lamps and battery power as the car does': (K) => {
    assert.deepEqual(['2', '3', '4', '1', null].map(K.gearLabel), ['D', 'P', 'R', 'N', '']);
    assert.equal(K.flowLabel('x|regen'), 'Regenerando');
    assert.equal(K.flowLabel(null), 'Potência');
    assert.deepEqual([K.lampOn('1'), K.lampOn('0'), K.lampOn(''), K.lampOn(null)], [true, false, false, false]);
    const kw = K.playerKw({ hvA: { t: [10, 20], v: ['10', '-5'] }, hvV: { t: [0], v: ['400'] }, kw: { t: [15], v: [7] } });
    assert.deepEqual(kw, { t: [10, 15, 20], v: [4, 7, -2] });
  },
  'a trip\'s figures come out in the car\'s groups, with its icons': (K) => {
    const fmt = {
      km: (v) => v + ' km', duration: (ms) => ms / 60000 + ' min', fuel: () => '14 km/L', ev: () => '4 kWh/100', pct: (v) => Math.round(v * 100) + '%',
      fixed: (v, d) => Number(v).toFixed(d).replace('.', ','),
      settings: (segs) => K.settingRows(segs, { km: (v) => v + ' km', fuel: (v) => v + ' km/L', ev: (v) => v + ' kWh' }),
    };
    const t = { km: 10, driveMs: 1200000, maxKmh: 69, climbM: NaN, stops: 6, harshAccel: 3, harshBrake: 0, fuelL: 0.684, kwhOut: 1.84, kwhIn: 1.45, evShare: 0.43 };
    const detail = { stops: [{ kind: 'refuel', amount: 30 }, { kind: 'charge', amount: 40 }, { kind: 'charge', amount: 2 }], settingSegments: [{ label: 'Normal · EV', km: 8 }, { label: 'Sport', km: 0.01 }] };
    const rows = K.tripStats(t, detail, fmt);
    const v = (g, k) => (rows.find((r) => r.g === g && r.k === k) || {}).v;
    assert.equal(v('trip', 'VELOC. MÉDIA'), '30 km/h');
    assert.equal(v('trip', 'SUBIDA'), '—');
    assert.equal(v('trip', 'PARADAS'), '6');
    assert.equal(K.tripStats(Object.assign({}, t, { stops: [] }), detail, fmt).find((r) => r.k === 'PARADAS').v, '—', 'a list is not a count');
    assert.equal(v('fuel', 'USADO'), '0,68 L');
    assert.equal(v('fuel', 'ABASTECIDO'), '30,0 L');
    assert.equal(v('ev', 'RECARREGADO'), '+42% de bateria');
    assert.equal(K.tripStats(t, null, fmt).some((r) => r.k === 'ABASTECIDO' || r.k === 'RECARREGADO'), false);
    const groups = K.statGroups(rows);
    assert.deepEqual(groups.map((g) => g.label), ['VIAGEM', 'COMBUSTÍVEL', 'ELÉTRICO', 'AJUSTES']);
    assert.deepEqual(groups[3].rows.map((r) => r.k), ['Normal · EV'], 'a stretch under 50 m is left out');
    const used = (g) => groups.find((x) => x.cls === g).rows.find((r) => r.k === 'USADO');
    assert.equal(used('fuel').i, K.STAT_ICONS.fuel);
    assert.equal(used('ev').i, K.STAT_ICONS.battery);
    assert.equal(groups[0].rows[0].s, 'Distância');
  },
  'city against road needs 2 km a side and says which way the fuel went': (K) => {
    const f = { kmPerL: (b) => b.km / b.fuelL, fuel: (v) => v.toFixed(1), ev: (v) => v.toFixed(1) };
    const s = K.citySplit({ km: 4, evKm: 3, iceKm: 1, fuelL: 0.2 }, { km: 6, evKm: 0, iceKm: 6, fuelL: 0.5 }, f);
    assert.equal(s.city.pct, 40);
    assert.equal(s.city.evPct, 75);
    assert.equal(s.city.fuel, '20.0');
    assert.match(s.insight, /^Combustível por km: 67% maior na estrada/);
    assert.equal(K.citySplit({ km: 1.5, fuelL: 0.1 }, { km: 6, fuelL: 0.5 }, f).city.fuel, 'poucos dados');
    assert.equal(K.citySplit(null, { km: 6 }, f), null);
  },
};

const MUTANTS = [
  ['Math.abs(epoch - clipStart) < 10000 ? epoch - clipStart : 0', '0'],
  ["if (n && s.v[n - 1] === value) continue;", ''],
  ['if (t > end) break;', ''],
  ['if (!(at >= 0 && at <= total) || inside(at)) return;', 'if (!(at >= 0 && at <= total)) return;'],
  ["return g === 2 ? 'D' : g === 3 ? 'P'", "return g === 3 ? 'D' : g === 2 ? 'P'"],
  ['for (var k = 0; k < gap.t.length; k++) all.push([gap.t[k], gap.v[k]]);', ''],
  ["if (refuelL > 0) rows.push({ g: 'fuel', k: 'ABASTECIDO'", "if (refuelL >= 0) rows.push({ g: 'fuel', k: 'ABASTECIDO'"],
  ["return (sp.kind === 'charge') === charge;", "return sp.kind === 'charge';"],
  ["var fixed = f.fixed || function (v, d) { return Number(v).toFixed(d); };", "var fixed = function (v, d) { return Number(v).toFixed(d); };"],
  ['return Number(g.km) >= 0.05;', 'return true;'],
  ["var hit = STAT_LABELS[group + ':' + k] || STAT_LABELS[k]", 'var hit = STAT_LABELS[k]'],
  ['if (!last || last.g !== g) {', 'if (!last) {'],
  ['var enough = km >= 2;', 'var enough = km >= 1;'],
  ["insight = 'Combustível por km: ' + Math.round(Math.abs(diff) * 100) + '% ' + (diff < 0 ? 'menor' : 'maior')", "insight = 'Combustível por km: ' + Math.round(Math.abs(diff) * 100) + '% ' + (diff > 0 ? 'menor' : 'maior')"],
];

const take = (name) => {
  const start = PAGE.indexOf(name);
  assert.ok(start >= 0, 'page has ' + name);
  const brace = PAGE.indexOf('{', start);
  let depth = 0;
  for (let i = brace; i < PAGE.length; i++) {
    if (PAGE[i] === '{') depth++;
    if (PAGE[i] === '}' && --depth === 0) return PAGE.slice(start, i + 1);
  }
  throw new Error('unterminated ' + name);
};

const K = loadKit(KIT_SRC);
let ran = 0;
for (const [name, fn] of Object.entries(CHECKS)) { fn(K); ran++; console.log('ok -', name); }
for (const [from, to] of MUTANTS) {
  assert.ok(KIT_SRC.includes(from), `mutant anchor present: ${from}`);
  const M = loadKit(KIT_SRC.replace(from, to));
  const caught = Object.values(CHECKS).some((fn) => { try { fn(M); return false; } catch (e) { return true; } });
  assert.ok(caught, `mutant survived: ${to || '(removed) ' + from}`);
}
console.log(`ok - ${MUTANTS.length} mutants caught`);

// The car's player reads the same helpers: one copy of each rule.
const playerKw = HTML.includes('const kw = TripKit.playerKw(p.data);') && !HTML.includes("+this._recAt(p, 'hvV', a.t[i])");
const gear = HTML.includes("set(r.gear, TripKit.gearLabel(at('gear')));") && !HTML.includes("g === 2 ? 'D' : g === 3 ? 'P'");
assert.ok(playerKw && gear && HTML.includes('const on = (id) => TripKit.lampOn(at(id));'), 'the car player reads TripKit for kW, gear and lamps');
// The lamp and gauge icons: one list in the kit, none drawn inline on either side.
assert.ok(HTML.includes('TripKit.PLAYER_LAMPS.map(') && HTML.includes('TripKit.PLAYER_ICONS.soc') && !HTML.includes('M10 6 4 12l6 6'), 'the car player draws the kit\'s icons');
assert.ok(PAGE.includes('K.PLAYER_LAMPS.map(') && PAGE.includes('K.PLAYER_ICONS[id]') && !PAGE.includes('M10 6 4 12l6 6'), 'the viewer draws the kit\'s icons');
assert.deepEqual(K.PLAYER_LAMPS.map((l) => l.id), ['turnL', 'bsdL', 'lowB', 'highB', 'hazard', 'doors', 'fog', 'bsdR', 'turnR']);
for (const id of K.PLAYER_LAMPS.map((l) => l.id)) assert.ok(HTML.includes("r." + id + ".classList.toggle('on'"), 'the car lights ' + id);
// A car data file's clip plays from its off: 0 for a stick's own clip file, the box's atMs inside a cloud MP4.
assert.ok(PAGE.includes('off: Number(c.off) || 0 }));') && !PAGE.includes(': null, off: 0 }));'), 'a data file\'s clip keeps its place in the file');
assert.ok(PAGE.includes('K.playerKw(d)') && PAGE.includes('K.addTlm(d, c.tlm') && PAGE.includes('K.gearLabel(at('), 'the viewer reads TripKit for the same');
ran++;
console.log('ok - the car player and the viewer share the panel rules');

// The trip page's own figures: the chart's scales, AJUSTES as a timeline, a refuel's facts.
{
  const helpers = "const n1 = (v, d = 1) => (isFinite(v) ? Number(v).toFixed(d).replace('.', ',') : '–');\n"
    + "const n0 = (v) => (isFinite(v) ? Math.round(v).toLocaleString('pt-BR') : '–');\n"
    + "const money = (v) => (isFinite(v) ? 'R$ ' + n1(v, 2) : '—');\n";
  const fns = new Function('K', helpers + [take('function axisTicks'), take('function settingRuns'), take('function settingSpans'), take('function stopFacts')].join('\n')
    + '\nreturn { axisTicks, settingRuns, settingSpans, stopFacts };')(K);
  // Round values on the scales and the grid: -30..40 kW reads -20, 0, 20, 40, not quarters of 17.5.
  assert.deepEqual(K.niceTicks(-30, 40, 4), [-20, 0, 20, 40]);
  assert.deepEqual(K.niceTicks(0, 80, 4), [0, 20, 40, 60, 80]);
  assert.deepEqual(K.niceTicks(93, 97, 4), [93, 94, 95, 96, 97]);
  assert.deepEqual(fns.axisTicks(-30, 40).map((x) => x[1]), ['-20', '0', '20', '40']);
  assert.deepEqual(fns.axisTicks(0, 0.4).map((x) => x[1]), ['0,0', '0,1', '0,2', '0,3', '0,4'], 'a small step keeps a decimal');
  // The smooth line: one point per few pixels, the mean of its samples; a gap splits it.
  const runs0 = K.smoothRuns({ t: [0, 1, 2, 3, 10, 13, 14], v: [0, 2, NaN, 5, 6, 8, 10] }, (t) => t * 10, (v) => v, 25);
  assert.deepEqual(runs0, [[[5, 1]], [[30, 5], [75, 5], [100, 6], [135, 9]]], 'a gap splits; a long wait holds its value; 130 and 140 px share a bucket');
  const carCharts = HTML.split('TripKit.drawChart(').slice(1).map((x) => x.slice(0, 300));
  assert.ok(carCharts.length >= 2 && carCharts.every((x) => !/smooth/.test(x)) && PAGE.includes('smooth: true, grid'), 'the smooth look is the viewer\'s; the car keeps its steps');
  assert.ok(PAGE.includes("box.addEventListener('pointerleave', () => { hideTip(); if (leaveFn) leaveFn(); });") && PAGE.includes('showTip(xOf(ev))'), 'a tip follows the pointer');
  // One trip page with its video: the chart's clock (from its first sample) and the trip's (from
  // its start) map both ways, so playing moves the cursor and a click on the chart seeks the video.
  const clock2 = new Function(take('function chartClock') + '\n' + PAGE.split('\n').find((l) => l.startsWith('const onChartClock')) + '\nreturn { chartClock, onChartClock };')();
  const clk = clock2.chartClock({ timed: true, start: 1000060000 }, 1000000000);
  assert.equal(clk.toTrip(0), 60000, 'the chart starts a minute into the trip');
  assert.equal(clk.toChart(clk.toTrip(12345)), 12345);
  assert.equal(clock2.chartClock({ timed: false, start: 5 }, 0), null, 'a chart drawn by sample has no clock');
  assert.deepEqual(clock2.onChartClock({ t: [60000, 90000], v: [1, 2] }, clk), { t: [0, 30000], v: [1, 2] }, 'the clips\' lines on the chart\'s clock');
  assert.ok(PAGE.includes("if (trip) leave = tripPage(trip, m[1] === 'video');") && !PAGE.includes('function playerPage'), 'the video link opens the trip page, video shown');
  assert.ok(PAGE.includes("x.classList.toggle('novideo', !videoOn); x.classList.toggle('nomap', !mapOn);") && PAGE.includes('localStorage.setItem(VIDEO_KEY') && PAGE.includes('localStorage.setItem(MAP_KEY'),
    'the video and the map hide, the other takes the row; the choices are kept');
  assert.ok(PAGE.includes('const media = el(\'div\', { cls: \'media\' }, hasVideo ? screen : null, strip, mapBox, el(\'div\', { cls: \'box mapfoot\' }, mChips, legend));')
    && PAGE.includes('grid-template-areas: "screen map" "strip foot"'), 'the moment under the video, the map\'s colours under the map');
  assert.ok(PAGE.includes('@container (min-width: 1300px)') && PAGE.includes('.strip .s-row { display: contents; }'), 'the moment on one line where it is wide');
  assert.ok(PAGE.includes('set(vclk, timeOf(start + P.t));') && PAGE.includes('.media:not(.novideo) .strip .clk { display: none; }'), 'the clock on the picture');
  assert.ok(PAGE.includes("r.v12.classList.toggle('low', v12 < 12);") && !PAGE.includes("'bateria 12 V: '"), 'the 12 V battery as a battery');
  assert.ok(PAGE.includes("el('small', {}, 'Ext'), r.tOut = el('b')") && PAGE.includes('r.temps.hidden = !isFinite(out) && !isFinite(inside);') && !PAGE.includes("'° fora'"), 'the temperatures: a thermometer, Ext and Int');
  assert.ok(PAGE.includes("const ic = kw < 0 ? 'regen' : mode === 'Motor' ? 'fuel' : 'bolt';") && PAGE.includes("el('small', { cls: 'cap' }, 'Instantâneo')") && PAGE.includes("el('div', { cls: 's-gauges' }, gauge('soc', 'Bateria'), gauge('fuel', 'Tanque'))"), 'power and consumption as figures with icons, the gauges to the right');
  assert.ok(PAGE.includes("draggable: !!dragFn") && PAGE.includes("car.on('drag', () => { if (dragFn) dragFn(car.getLngLat()); });") && PAGE.includes('map.onCarDrag((ll, end) => {'), 'dragging the car scrubs');
  {
    const src = PAGE.slice(PAGE.indexOf('function routeAt('), PAGE.indexOf("const VIDEO_KEY"));
    const fns = new Function(src + 'return { routeAt, routeNearest };')();
    const R = [{ t: 0, lon: 0, lat: 0 }, { t: 100, lon: 1, lat: 0 }];
    assert.deepEqual(fns.routeAt(R, 25), [0.25, 0], 'the car between two fixes far apart');
    assert.equal(fns.routeAt(R, 200), null);
    assert.equal(Math.round(fns.routeNearest(R, 0.6, 0.1).t), 60, 'a point beside a long stretch goes to its middle, not to a fix');
    const twice = [{ t: 0, lon: 0, lat: 0 }, { t: 100, lon: 1, lat: 0 }, { t: 200, lon: 0, lat: 0 }];
    assert.equal(Math.round(fns.routeNearest(twice, 0.5, 0, 140).t), 150, 'a drag stays on the pass it is on');
  }
  {
    assert.ok(PAGE.includes('placeCar(P.t, P.following && !P.dragging);') && PAGE.includes('placeCar(T, P.following);') && !PAGE.includes("'Seguir'"), 'centring the car is not only while it plays');
    assert.ok(PAGE.includes("extentBtn.addEventListener('click', () => { setFollow(false); moved = false; fit(); });"), 'the whole route again');
  }
  assert.ok(PAGE.includes('if (P.hover != null) return;') && PAGE.includes('chart.onLeave(() => { P.hover = null; paint(true); });'), 'the strip follows the pointer, then playback again');
  const segs = [
    { t: 0, endT: 600000, label: 'Normal · EVP', powerMode: 1, km: 8, fuelL: 0.4, kwhOut: 1, kwhIn: 0.2, driveMs: 1 },
    { t: 600000, endT: 700000, label: 'Normal · EVP', powerMode: 1, km: 0, fuelL: 0, kwhOut: 0, kwhIn: 0, driveMs: 1 },
    { t: 700000, endT: 1000000, label: 'Eco · EV', powerMode: 3, km: 2, fuelL: 0, kwhOut: 0.3, kwhIn: 0.1, driveMs: 1, kmPerL: null, kwhPer100Km: 10 },
  ];
  const runs = fns.settingRuns(segs);
  assert.equal(runs.length, 2, 'one label, one row');
  assert.equal(runs[0].km, 8);
  assert.equal(runs[0].endT, 700000, 'the joined stretch ends where its last part did');
  assert.equal(runs[0].kmPerL, 20);
  assert.equal(Math.round(runs[0].kwhPer100Km), 10);
  assert.equal(runs[1].kmPerL, null, 'no fuel, no rate');
  assert.equal(segs[0].km, 8, 'the trip itself is left as it was');
  const spans = fns.settingSpans({ startMs: 0, endMs: 1000000, settingSegments: segs });
  assert.deepEqual(spans.map((x) => [x.drive, x.power, Math.round(x.from), Math.round(x.width)]), [['Normal', 'pw-evp', 0, 70], ['Eco', 'pw-ev', 70, 30]]);
  assert.deepEqual(fns.stopFacts({ kind: 'refuel', amount: 30, before: 10, after: 90 }, 6), { charge: false, what: '+30,0 L', levels: '10% → 90%', cost: 'R$ 180,00' });
  assert.deepEqual(fns.stopFacts({ kind: 'charge', amount: 45, before: 20, after: 65 }, 6), { charge: true, what: '+45%', levels: '20% → 65%', cost: '' });
  assert.equal(fns.stopFacts({ kind: 'refuel' }, 6).what, 'Abastecimento');
  // Wired: the car's groups without the two drawn here, the price editor in CUSTO, the stops on the map.
  assert.ok(PAGE.includes('Object.assign({}, STAT_FORMAT, { settings: null, split: null })'), 'AJUSTES and CIDADE E ESTRADA are drawn once');
  assert.ok(PAGE.includes('if (settings && cost) cost.after(settings);') && PAGE.includes('[stopsList(t), settings && !cost ? settings : null, splitCard(t)]')
    && PAGE.includes('{ cost: priceEditor(paintCards) }'), 'AJUSTES beside CUSTO, then the refuels and CIDADE E ESTRADA');
  assert.ok(PAGE.includes('map.setStops(') && PAGE.includes('K.cost(t, p.fuel, p.kwh)'));
  const carPrices = /const H6_DEFAULT_ENERGY_PRICES = \{\s*fuel: ([\d.]+),\s*kwh: ([\d.]+),\s*\};/.exec(HTML);
  assert.ok(carPrices, 'the car\'s default prices');
  assert.deepEqual(K.DEFAULT_PRICES, { fuel: Number(carPrices[1]), kwh: Number(carPrices[2]) }, 'the viewer costs trips at the car\'s default prices');
  ran++;
  console.log('ok - the trip page: scales, settings timeline, refuels and cost');
}

// A sync app's "Impulse Viagens (1).html" reads "viagens (1).js" beside it: the page's own loader, run.
{
  const m = /<script>\s*(\/\/ A sync app[\s\S]*?)<\/script>/.exec(PAGE);
  assert.ok(m, 'the numbered-copy loader is in the page');
  const load = (path, trips) => {
    const wrote = [];
    new Function('window', 'location', 'document', m[1])({ IMPULSE_TRIPS: trips }, { pathname: path }, { write: (h) => wrote.push(h) });
    return wrote.join('');
  };
  assert.equal(load('/G:/Impulse/Impulse%20Viagens%20(1).html'), '<script src="viagens%20(1).js"></script>');
  assert.equal(load('/G:/Impulse/Impulse%20Viagens%20(12).html'), '<script src="viagens%20(12).js"></script>');
  assert.equal(load('/G:/Impulse/Impulse%20Viagens.html'), '', 'the plain page has viagens.js only');
  assert.equal(load('/G:/Impulse/Impulse%20Viagens%20(1).html', {}), '', 'viagens.js found: nothing more');
  ran++;
  console.log('ok - a numbered copy of the page reads its numbered data');
}

// VIAGENS → DADOS: the car's screen and the viewer's trip page draw the kit's rows, groups and icons.
const carStats = ['TripKit.tripStats(t, detail, {', 'return TripKit.statIcon(group, r);', 'return TripKit.statGroups(rows);', 'return TripKit.citySplit(city, road, {', 'return TripKit.settingRows(segments, {'];
for (const call of carStats) assert.ok(HTML.includes(call), 'the car reads ' + call);
assert.ok(!HTML.includes('const ICONS = { bars:') && !HTML.includes("{ g: 'trip', k: 'DISTÂNCIA'"), 'the rows and icons are not also in index.html');
assert.ok(PAGE.includes('K.statGroups(K.tripStats(') && PAGE.includes('K.statIcon(g.cls, row)'), 'the viewer draws the same');
// The history page adds trips up itself: electric km never above the total, refuels and charges counted.
// eslint-disable-next-line no-new-func
const sumTrips = new Function('K', 'return ' + take('function sumTrips'))(K);
const sum = sumTrips([{ km: 4, evKm: 4.2, fuelL: 0, stops: [{ kind: 'charge', amount: 30 }] }, { km: 6, evKm: 1, fuelL: 0.5, stops: [{ kind: 'refuel', amount: 20 }] }]);
assert.deepEqual([sum.km, sum.evKm, sum.refuels, sum.refuelL, sum.charges, sum.chargePct], [10, 5, 1, 20, 1, 30]);
ran++;
console.log('ok - the car\'s trip figures and the viewer\'s are one copy');

// One file: every marked tag inlined, the car's data file left as a plain script beside it.
const built = buildTripViewer();
assert.ok(!/ data-inline>/.test(built), 'nothing left to inline');
assert.ok(built.includes('<script src="viagens.js"></script>'), 'the car data file stays a reference');
assert.ok(built.includes('window.TripKit') || built.includes('root.TripKit = kit'), 'tripKit.js is inside');
assert.ok(built.includes('maplibregl'), 'MapLibre is inside');
const pageScript = built.slice(built.lastIndexOf("<script>\n'use strict';") + 8, built.lastIndexOf('</script>'));
// eslint-disable-next-line no-new-func
new Function(pageScript);
ran++;
console.log('ok - the build is one file and its script parses');

// The trip box, as TripMp4 lays it out: [ftyp][mdat][uuid: TRIP_UUID + gzip(JSON)], read by the page's own code.
const uuid = Buffer.from([0x49, 0x6d, 0x70, 0x54, 0x72, 0x69, 0x70, 0x56, 0x9c, 0x41, 0x7e, 0x02, 0xb5, 0x33, 0x0d, 0x68]);
const box = (type, body) => { const h = Buffer.alloc(8); h.writeUInt32BE(8 + body.length); h.write(type, 4, 'latin1'); return Buffer.concat([h, body]); };
const doc = { format: 'impulse-trip-video', version: 1, part: 1, parts: 1, clips: [{ start: T0, atMs: 0, ms: 60000, tlm: TLM }], trip: null };
const mp4 = Buffer.concat([box('ftyp', Buffer.from('isom0000')), box('mdat', Buffer.alloc(1000)), box('uuid', Buffer.concat([uuid, gzipSync(JSON.stringify(doc))]))]);
const uuidLine = PAGE.split('\n').find((l) => l.startsWith('const TRIP_UUID'));
// eslint-disable-next-line no-new-func
const readTripBox = new Function(uuidLine + '\nreturn ' + take('async function readTripBox'))();
const read = await readTripBox(new Blob([mp4]));
assert.deepEqual(read, doc);
assert.equal(await readTripBox(new Blob([box('ftyp', Buffer.from('isom0000')), box('mdat', Buffer.alloc(10))])), null);
const wrong = Buffer.from(mp4);
wrong[mp4.length - (gzipSync(JSON.stringify(doc)).length + 16) + 3] ^= 1;
assert.equal(await readTripBox(new Blob([wrong])), null, 'another uuid box is not ours');
ran++;
console.log('ok - the page reads a trip MP4\'s box');
console.log(`${ran} checks passed`);
