// Compare sampled model/camera transforms in the two dedicated DEMO viewers.
import assert from 'node:assert/strict';
import {readFileSync, writeFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import {layerTimes} from './android9-presentation.mjs';

const models = ['phev34', 'hev', 'phev19', 'gt'];
const parts = ['door', 'window', 'hatch', 'mirrors', 'roof', 'shade'];
const round = (x, digits = 2) => Number(x.toFixed(digits));
const read = path => JSON.parse(readFileSync(path, 'utf8'));

function validate(rows, name) {
  assert(rows?.length >= 2, 'Missing trace ' + name);
  for (const [i, row] of rows.entries()) {
    assert(row.length >= 12 && row.every(Number.isFinite), 'Invalid sample in ' + name);
    assert(row[3] > 0 && row[0] >= 0 && (!i || row[0] >= rows[i - 1][0]), 'Invalid time or radius in ' + name);
  }
}

// Each trace has a baseline row immediately before the command. Use linear
// interpolation only between samples, holding the final value after the last one.
function interpolate(a, b, fraction) {
  return a + (b - a) * fraction;
}

function at(points, time) {
  const i = points.findIndex(p => p[0] >= time);
  if (!i) return points[0][1];
  if (i < 0) return points.at(-1)[1];
  const [t0, p0] = points[i - 1], [t1, p1] = points[i];
  return interpolate(p0, p1, (time - t0) / (t1 - t0));
}

function crossing(points, goal) {
  const i = points.findIndex(p => p[1] >= goal);
  assert(i > 0, 'Incomplete travel to ' + goal);
  const [t0, p0] = points[i - 1], [t1, p1] = points[i];
  return interpolate(t0, t1, (goal - p0) / (p1 - p0));
}

export function compare(web, native, column) {
  const summarize = rows => {
    const first = rows[0][column], end = rows.at(-1)[column], delta = end - first;
    assert(Number.isFinite(delta) && Math.abs(delta) > 1e-5, 'Stationary trace');
    const points = rows.map(row => [row[0], (row[column] - first) / delta]);
    const stats = {
      samples: rows.length - 1,
      start: round(first, 5), end: round(end, 5),
      t50: round(crossing(points, .5)), t90: round(crossing(points, .9)),
      t99: round(crossing(points, .99)),
      firstEnd: round(points.find(p => p[1] >= 1 - 1e-6)[0]),
    };
    return {stats, points};
  };
  const a = summarize(web), b = summarize(native);
  const end = Math.max(a.stats.t99, b.stats.t99);
  let sum = 0, peak = 0, count = 0;
  for (let t = 10; t <= end; t += 10) {
    const diff = 100 * Math.abs(at(a.points, t) - at(b.points, t));
    sum += diff;
    peak = Math.max(peak, diff);
    count++;
  }
  const metrics = {web: a.stats, native: b.stats};
  // A pinch can complete on the first frame. Do not infer an easing curve.
  if (column !== 3 && count) Object.assign(metrics, {meanPp: round(sum / count), peakPp: round(peak)});
  return {metrics, web: a.points, native: b.points};
}

// Separate angular displacement per submitted sample from elapsed time.
// Compare against each engine's starting pose without rescaling its travel.
export function orbitError(web, native, column, degrees) {
  const delta = (rows, i) => rows[i][column] - rows[0][column];
  const frames = Math.min(web.length, native.length) - 1;
  let peak = 0, peak99 = 0, through99 = 0;
  for (let i = 1; i <= frames; i++) {
    const a = delta(web, i), b = delta(native, i);
    peak = Math.max(peak, Math.abs(a - b));
    if (!through99 && Math.min(a, b) >= .99 * degrees) {
      through99 = i;
      peak99 = peak;
    }
  }
  assert(through99, 'Incomplete orbit at common frame indices');
  return {frames, through99, peakDegrees: round(peak, 6), peakDegrees99: round(peak99, 6)};
}

// Pair each renderer submission with its recorded pose. The window may also
// present UI buffers, so compare frequencies over the same interval only.
export function gestureCadence(data, poses, through99) {
  const {startNs,endNs,syncStartNs,syncEndNs,skipped,deferred,vsyncProbeSubmitNs:rows} = data;
  assert([startNs,endNs,syncStartNs,syncEndNs].every(v=>Number.isSafeInteger(v) && v>0));
  assert([skipped,deferred].every(v=>Number.isSafeInteger(v) && v>=0));
  assert(Number.isInteger(through99) && through99>=3 && through99<=rows.length);
  assert.equal(rows.length+1,poses.length,'Different timing and pose counts');
  for (const [i,row] of rows.entries()) {
    const [vsync,probe,submit]=row;
    assert(row.length===3 && row.every(Number.isSafeInteger) && submit>=0 && vsync<=probe &&
      probe>=startNs && probe<=endNs && (!i || vsync>rows[i-1][0] && probe>rows[i-1][1]),'Invalid frame clock');
    assert(Math.abs((probe-startNs)/1e6-poses[i+1][0])<.001,'Different gesture captures');
  }
  const frames=rows.slice(0,through99);
  const begin=frames[0][1], end=frames.at(-1)[1];
  const {periodNs,times,duplicates}=layerTimes(data.layerHistory,begin,end);
  assert(times.length>2 && times[0]-begin<=periodNs*5 && end-times.at(-1)<=periodNs*5,
    'Insufficient layer history for the gesture');
  const hz = stamps => round(1e9*(stamps.length-1)/(stamps.at(-1)-stamps[0]),3);
  const stats = values => {
    values.sort((a,b)=>a-b);
    const i=values.length>>1;
    const p50=values.length%2 ? values[i] : (values[i-1]+values[i])/2;
    return {p50:round(p50/1e6,3),p99:round(values[Math.ceil(values.length*.99)-1]/1e6,3)};
  };
  return {syncStartNs,syncEndNs,periodNs,through99,vsyncHz:hz(frames.map(r=>r[0])),
    probeHz:hz(frames.map(r=>r[1])),layerHz:hz(times),presentations:times.length,duplicates,
    missedIntervals:frames.filter(([v],i)=>i && v-frames[i-1][0]>1.5*syncStartNs).length,
    submitMs:stats(frames.map(r=>r[2])),beforeSubmitMs:stats(frames.map(([v,p,s])=>p-v-s)),
    firstProbeMs:round((begin-startNs)/1e6,3),skippedTotal:skipped,deferredTotal:deferred};
}

export function measure(reference, load, loadTiming) {
  const metrics = {}, series = {};
  const actions = ['drag', 'picker', 'tilt', 'pinch', 'open', 'close'];
  const repeats = models.filter(model => reference.views[model + '-dragRepeat']);
  if (repeats.length) {
    assert.equal(repeats.length, models.length, 'Missing repeat for a trim');
    actions.splice(1, 0, 'dragRepeat');
  }
  for (const model of models) {
    const report = metrics[model] = {};
    const chart = series[model] = {};
    let baseline;
    for (const action of actions) {
      const key = model + '-' + action;
      const original = reference.views[key];
      assert.equal(original?.desk, 1, 'Wrong desktop for ' + key);
      const a = original.frames, b = load(key);
      validate(a, key);
      validate(b, key);
      if (action === 'drag') baseline = [a[0], b[0]];
      if (action === 'dragRepeat') {
        for (const [i, row] of [a[0], b[0]].entries()) {
          const first = baseline[i];
          assert(Math.abs(row[1] - first[1]) < .05 && Math.abs(row[2] - first[2]) < .05
            && Math.abs(row[3] / first[3] - 1) < .001, 'Different starting camera for ' + key);
        }
      }
      const travel = action === 'open' || action === 'close';
      const traces = travel ? parts.map((part, i) => [action + '-' + part, 6 + i]) :
        [[action, action === 'pinch' ? 3 : action === 'tilt' ? 2 : 1]];
      for (const [name, column] of traces) {
        const {metrics: entry, web, native} = compare(a, b, column);
        if (travel) {
          const target = action === 'open' ? 1 : 0;
          for (const rows of [a, b]) {
            assert.equal(rows[0][column], 1 - target);
            assert.equal(rows.at(-1)[column], target);
          }
        } else {
          const ratio = rows => round(rows.at(-1)[3] / rows[0][3], 6);
          entry.radiusRatio = [ratio(a), ratio(b)];
          if (action === 'drag' || action === 'dragRepeat' || action === 'tilt') {
            entry.byFrame = orbitError(a, b, column, action === 'tilt' ? 36 : 90);
            if (loadTiming && action !== 'tilt')
              entry.cadence = gestureCadence(loadTiming(key), b, entry.byFrame.through99);
            const drift = rows => round(Math.max(...rows.map(row => Math.abs(row[3] / rows[0][3] - 1))), 7);
            entry.radiusDrift = [drift(a), drift(b)];
          }
        }
        report[name] = entry;
        chart[name] = {web, native};
      }
    }
  }
  return {metrics, series};
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const [web, native, output, option] = process.argv.slice(2);
  if (!output || (option && option !== '--cadence'))
    throw new Error('Expected web.json, native trace directory, output.json and optional --cadence');
  const timing = option ? key => read(resolve(native,'cadence',key+'.json')) : undefined;
  const {metrics} = measure(read(web), key => read(resolve(native, key + '.json')),timing);
  writeFileSync(output, JSON.stringify(metrics, null, 2) + '\n');
}
