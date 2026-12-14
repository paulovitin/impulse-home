import assert from 'node:assert/strict';
import {setTimeout as sleep} from 'node:timers/promises';

// Android 9's per-layer SurfaceFlinger history contains at most 127 entries.
// Column two is the presentation time. Several buffers can share one refresh.
// A trailing sample and a full-window sample refer to the same layer.
export const animated = ['orbit', 'drive', 'xray'];

export function activityLayer(list, activity) {
  const exact = list.split(/\r?\n/).filter(line =>
    line.startsWith(activity+'#') && /^\d+$/.test(line.slice(activity.length+1)));
  assert.equal(exact.length, 1, 'Expected one activity layer');
  return exact[0];
}

// Anchor the five intermediate reads to a common clock so ADB overhead
// cannot accumulate between reads. The caller adds the final snapshot.
export async function motionHistory(read, start = performance.now(), wait = sleep) {
  const history = [];
  for (let i=1; i<=5; i++) {
    await wait(Math.max(0, start+i*1650-performance.now()));
    history.push(read());
  }
  return history;
}

const stages = ['total','layout','draw','sync','commands','swap','unknownDelay','input','animation'];

// An idle window can legitimately draw no frames during the measurement.
export function verifyWindowStats({name,windowMs:w,panelTrace}) {
  assert(w && Number.isFinite(w.budgetMs) && w.budgetMs > 0, 'Missing Android window metrics for '+name);
  assert([w.samples,w.dropped,w.overBudget].every(v=>Number.isSafeInteger(v) && v>=0));
  assert(w.overBudget <= w.samples);
  if (w.outsidePanels !== undefined || panelTrace?.some(step=>step.windowMs !== undefined)) {
    assert(name==='panels' && panelTrace?.length===10 && w.outsidePanels);
    let samples = 0, late = 0;
    for (const block of [w.outsidePanels,...panelTrace.map(step=>step.windowMs)]) {
      assert(block && [block.samples,block.overBudget].every(n=>Number.isSafeInteger(n) && n>=0));
      assert(block.overBudget<=block.samples);
      samples += block.samples;
      late += block.overBudget;
      if (block === w.outsidePanels) continue;
      assert(block.samples>0 && block.peak, 'Missing panel window samples');
      for (const stage of stages) {
        const duration = block.peak[stage];
        assert(Number.isFinite(duration) && duration>=0 && duration<=w[stage]?.max, 'Invalid panel '+stage);
      }
      assert.equal(block.peak.total>w.budgetMs,block.overBudget>0);
    }
    assert.equal(samples,w.samples,'Unaccounted panel frames');
    assert.equal(late,w.overBudget,'Unaccounted late frames');
  }
  if (!w.samples) {
    assert(!animated.includes(name) && !w.total, 'No window samples for '+name);
    return;
  }
  for (const stage of stages) {
    const values = ['p50','p90','p99','max'].map(key=>w[stage]?.[key]);
    assert(values.every((v,i)=>Number.isFinite(v) && v >= (i ? values[i-1] : 0)),
      'Invalid '+stage+' durations for '+name);
  }
  assert.equal(w.total.max > w.budgetMs,w.overBudget > 0);
}

export function layerTimes(raw, startNs, endNs) {
  const [period, ...lines] = raw.trim().split(/\r?\n/);
  const periodNs = Number(period);
  assert(Number.isSafeInteger(periodNs) && periodNs > 0 && periodNs <= 100e6, 'Invalid refresh period');
  assert(Number.isSafeInteger(startNs) && Number.isSafeInteger(endNs) && startNs>0 && endNs>startNs,
    'Missing sample clock');
  const times = [];
  let duplicates = 0;
  for (const line of lines) {
    const fields = line.trim().split(/\s+/);
    assert(fields.length === 3 && fields.every(x => /^\d+$/.test(x)), 'Malformed layer history');
    if (fields[1] === '9223372036854775807') continue; // fence still pending
    const time = Number(fields[1]);
    assert(Number.isSafeInteger(time), 'Invalid presentation time');
    if (!time || time < startNs || time > endNs) continue;
    assert(!times.length || time >= times.at(-1), 'Unordered presentation times');
    if (time === times.at(-1)) duplicates++;
    else times.push(time);
  }
  return {periodNs,times,duplicates};
}

// Panels animate briefly, then stop drawing. Do not count the quiet time
// between actions as stutter. Each snapshot covers one open/close pair.
export function panelPresentations(row) {
  const {panelTrace:steps, panelLayers:layers, syncStart, syncEnd} = row;
  assert(row.name==='panels' && steps?.length===10 && layers?.length===5,
    'Expected a ten-second panel trace and five layer snapshots');
  const clock = syncStart || syncEnd
    ? {syncStartNs:syncPeriod(syncStart),syncEndNs:syncPeriod(syncEnd)} : {};
  const seen = new Set();
  const result = steps.map((step,i) => {
    const start = step.startedNs;
    assert(step.open === (i%2===0) && typeof step.card==='string' && step.card.length &&
      (step.open ? !seen.has(step.card) : step.card===steps[i-1].card), 'Invalid panel sequence');
    seen.add(step.card);
    assert(!i || start > steps[i-1].startedNs+350e6, 'Overlapping panel windows');
    // A present fence can still be pending in the first dump. Use the next
    // snapshot if it contains more completed frames in exactly this window.
    const pair = i >> 1;
    let capture = layerTimes(layers[pair],start,start+350e6);
    if (pair+1<layers.length) {
      const later = layerTimes(layers[pair+1],start,start+350e6);
      if (later.times.length>capture.times.length) capture = later;
    }
    const {periodNs,times,duplicates} = capture;
    assert(times.length>=2, 'Missing panel presentation times for '+step.card);
    const gaps = times.slice(1).map((time,j)=>time-times[j]);
    return {periodNs,frames:times.length,duplicates,firstMs:+((times[0]-start)/1e6).toFixed(2),
      spanMs:+((times.at(-1)-times[0])/1e6).toFixed(2),
      longestMs:+(Math.max(...gaps)/1e6).toFixed(2),
      longIntervals:gaps.filter(dt=>dt>periodNs*1.5).length};
  });
  return {clock,result};
}

// A single 127-entry dump cannot cover ten seconds of continuous animation.
// Distinct presentation times in [start,end) count once, including across dumps.
export function fullPresentation(history, start, end, periodsPerFrame) {
  assert(periodsPerFrame === 1 || periodsPerFrame === 2, 'Invalid display cadence');
  assert(Array.isArray(history) && history.length===6, 'Missing layer snapshots');
  assert(Number.isSafeInteger(start) && Number.isSafeInteger(end) && start>0 && end-start>=9.9e9,
    'Invalid layer measurement clock');
  const seen = new Set();
  let period, previous;
  for (const raw of history) {
    const {periodNs,times} = layerTimes(raw,1,Number.MAX_SAFE_INTEGER);
    assert(times.length && (!period || period===periodNs), 'Missing layer or changed refresh period');
    period = periodNs;
    if (previous) {
      assert(times.includes(previous), 'No overlap between layer snapshots');
    } else assert(times[0]<=start, 'Missing start of layer measurement');
    previous = times.at(-1);
    for (const t of times) if (t>=start && t<end) seen.add(t);
  }
  assert(previous>=end, 'Missing end of layer measurement');
  const offsetsNs = [...seen].sort((a,b)=>a-b).map(t=>t-start);
  assert(offsetsNs.length>2,'Insufficient presentations in measurement window');
  const gaps = offsetsNs.slice(1).map((t,i)=>t-offsetsNs[i]);
  return {periodNs:period, durationNs:end-start, frames:offsetsNs.length,
    fps:+(1e9*offsetsNs.length/(end-start)).toFixed(2), offsetsNs,
    longIntervals:gaps.filter(dt=>dt>period*(periodsPerFrame+.5)).length};
}

// Older hybrid-flow instrumentations use these field names on the wire.
export function fullPowerPresentation({powerHistory, powerStart, powerEnd}) {
  return fullPresentation(powerHistory,powerStart,powerEnd,2);
}

export function presentationStats(raw, endNs, syncStart, syncEnd, periodsPerFrame = 1) {
  assert(periodsPerFrame === 1 || periodsPerFrame === 2, 'Invalid display cadence');
  const {periodNs,times,duplicates} = layerTimes(raw,endNs-2e9,endNs);
  const spanNs = times.at(-1) - times[0];
  if (!(times.length > 2 && spanNs >= 1.5e9 && endNs - times.at(-1) < 250e6)) {
    const age = times.length ? (endNs-times.at(-1))/1e6 : 'none';
    const pending = (raw.match(/\b9223372036854775807\b/g) || []).length;
    assert.fail('Insufficient recent SurfaceFlinger history for this layer'
      + ' (frames='+times.length+', spanMs='+(times.length ? spanNs/1e6 : 0)
      + ', ageMs='+age+', duplicates='+duplicates+', pendingFields='+pending+')');
  }
  const gaps = times.slice(1).map((time, i) => time - times[i]);
  const stats = {periodNs, spanNs, frames:times.length, duplicates,
    fps:+(1e9 * (times.length - 1) / spanNs).toFixed(2),
    longIntervals:gaps.filter(dt => dt > periodNs * (periodsPerFrame + .5)).length,
    longestMs:+(Math.max(...gaps) / 1e6).toFixed(2)};
  if (periodsPerFrame === 2) stats.periodsPerFrame = periodsPerFrame;
  // Android 9 can schedule a different period from the nominal --latency
  // header. Preserve both endpoints without inferring missed frames from them.
  if (syncStart || syncEnd) {
    stats.syncStartNs = syncPeriod(syncStart);
    stats.syncEndNs = syncPeriod(syncEnd);
  }
  return stats;
}

export function syncPeriod(dump) {
  const value = Number(/^mPeriod:\s+(\d+) ns\b/m.exec(dump)?.[1]);
  assert(Number.isSafeInteger(value) && value > 0 && value <= 100e6, 'Invalid Android 9 DispSync period');
  return value;
}
