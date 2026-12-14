// Verify archived Android 9 comparison pairs without connecting to a device.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';
import { animated, verifyWindowStats } from './android9-presentation.mjs';

const preview = 'com.havalh6.viewer.nativepreview';
const scenarios = ['idle','orbit','drive','xray','power','panels','pages'];
const panelCards = ['climate','consumption','driving','range','power'];
const read = file => JSON.parse(readFileSync(file,'utf8'));

function validateWindow(sample) {
  for (const key of ['fps','cpu','pssMiB','jank','ui','missed']) {
    assert(Number.isFinite(sample[key]) && sample[key]>=0, 'Invalid '+key);
  }
  assert(sample.pssMiB>0 && sample.jank<=sample.ui && sample.missed<=sample.ui);
  if (animated.includes(sample.name)) assert(sample.fps>0);
  if (sample.name==='panels') assert.equal(sample.responseMs.length,10);
  if (sample.name==='pages') assert.equal(sample.responseMs.length,4);
  if (sample.responseMs) assert(sample.responseMs.every(ms=>Number.isFinite(ms) && ms>=0));
}

// Callback intervals are a scheduling proxy, not presentation or animation completion.
function verifyPanelTrace(sample) {
  const trace = sample.panelTrace;
  assert(Array.isArray(trace) && trace.length === panelCards.length*2);
  for (const [i,step] of trace.entries()) {
    assert(step && step.card===panelCards[i>>1] && step.open===(i%2===0), 'Wrong panel step '+i);
    const {dispatchMs,firstMs,secondMs} = step;
    assert([dispatchMs,firstMs,secondMs].every(Number.isFinite));
    assert(0<=dispatchMs && dispatchMs<=firstMs && firstMs<=secondMs && secondMs===sample.responseMs[i],
      'Invalid panel timing '+i);
  }
}

export function panelBreakdown(pairs) {
  const rows = [];
  for (const [i,card] of panelCards.entries()) for (const open of [true,false]) {
    const index = i*2+(open ? 0 : 1);
    for (const build of ['web','native']) {
      const steps = pairs.map(pair=>pair[build].samples.find(s=>s.name==='panels').panelTrace[index]);
      const mid = fn => +median(steps.map(fn)).toFixed(2);
      rows.push({card,open,build,dispatchMs:mid(s=>s.dispatchMs),waitFirstMs:mid(s=>s.firstMs-s.dispatchMs),
        betweenMs:mid(s=>s.secondMs-s.firstMs),responseMs:mid(s=>s.secondMs)});
    }
  }
  return rows;
}

function validateReference(sample) {
  assert(sample.visible && sample.model && sample.desktop===1 && !sample.errors.length);
  assert.equal(sample.dpr,1);
  assert(sample.window>=9.9 && sample.window<=10.5);
  assert.equal(sample.card, sample.name==='power' ? 'power' : null);
  assert.equal(sample.xray, sample.name==='xray');
  assert.equal(sample.orbit, sample.name==='orbit' || sample.name==='xray');
  assert(sample.name==='drive' ? sample.speed>0 : sample.speed===0);
}

function verifyFullMotion(sample) {
  const full = sample.fullPresentation;
  assert(full && full.periodNs===sample.presentation?.periodNs, 'Missing or incompatible full presentation');
  const {durationNs,offsetsNs,frames,fps,longIntervals,periodNs} = full;
  assert(Number.isSafeInteger(durationNs) && durationNs>=9.9e9 && durationNs<=10.5e9,
    'Invalid full presentation duration');
  assert(Array.isArray(offsetsNs) && frames===offsetsNs.length && frames>2 &&
    offsetsNs.every((t,i)=>Number.isSafeInteger(t) && t>=0 && t<durationNs && (!i || t>offsetsNs[i-1])),
    'Invalid presentation offsets');
  assert.equal(fps,+(frames*1e9/durationNs).toFixed(2), 'Invalid full presentation FPS');
  assert.equal(longIntervals,offsetsNs.filter((t,i)=>i && t-offsetsNs[i-1]>1.5*periodNs).length,
    'Invalid long interval count');
}

export function verifyPair(reference, native, requirePresentation = false, requireWindowStats = false, requireFull = false) {
  assert(reference.complete && native.complete, 'Both runs must be complete');
  assert.equal(native.pkg,preview);
  assert.equal(Number(native.sdk),28);
  assert.equal(native.seconds,10);
  assert.equal(native.boots.length,1);
  assert.equal(reference.boot.trim,'phev34');
  assert(reference.boot.visible && !reference.boot.welcome && reference.boot.focus===1);
  const boot = native.boots[0];
  assert(boot.dashboardMs>0 && boot.dashboardMs<=boot.doneMs, 'Missing dashboard draw');
  assert(boot.previewMs>0 && boot.previewMs<=boot.previewDrawMs &&
    boot.previewDrawMs<=boot.doneMs, 'Missing saved photo or handoff');
  const hasTrace = [reference,native].some(run=>run.samples.some(s=>'panelTrace' in s));
  const full = requireFull || [reference,native].some(run=>run.samples.some(s=>'fullPresentation' in s));
  for (const side of [reference,native]) {
    const times = side.boot || side.boots[0];
    assert(times.modelMs>0 && times.frameMs>0 && times.doneMs>=Math.max(times.modelMs,times.frameMs));
    assert.deepEqual(side.samples.map(row=>row.name),scenarios);
    for (const sample of side.samples) {
      if (side === native && requireWindowStats) verifyWindowStats(sample);
      validateWindow(sample);
      if (hasTrace && sample.name==='panels') verifyPanelTrace(sample);
      if (full && animated.includes(sample.name)) verifyFullMotion(sample);
      if (animated.includes(sample.name) && (full || requirePresentation || sample.presentation)) {
        const p = sample.presentation;
        assert(p && Number.isSafeInteger(p.spanNs) && p.spanNs>=1.5e9 && p.spanNs<=2e9 &&
          Number.isSafeInteger(p.periodNs) && p.periodNs>0 && p.periodNs<=100e6 &&
          Number.isInteger(p.frames) && p.frames>2 && p.frames<=127 &&
          Number.isInteger(p.duplicates) && p.duplicates>=0 && p.frames+p.duplicates<=127 &&
          Number.isInteger(p.longIntervals) && p.longIntervals>=0 && p.longIntervals<p.frames &&
          Number.isFinite(p.longestMs) && p.longestMs>=p.spanNs/(p.frames-1)/1e6-0.005 &&
          p.longestMs<=p.spanNs/1e6+0.005 &&
          p.fps===+(1e9*(p.frames-1)/p.spanNs).toFixed(2), 'Invalid presentation sample');
        if ('syncStartNs' in p || 'syncEndNs' in p) {
          assert([p.syncStartNs,p.syncEndNs].every(ns=>Number.isSafeInteger(ns) && ns>0 && ns<=100e6),
            'Invalid DispSync sample');
        }
      }
      if (side===reference) validateReference(sample);
      else assert(sample.elapsedMs>=9900 && sample.elapsedMs<=10500);
    }
  }
}

function median(values) {
  const sorted = values.slice().sort((a,b)=>a-b);
  const middle = sorted.length >> 1;
  return sorted.length%2 ? sorted[middle] : (sorted[middle-1]+sorted[middle])/2;
}

// One vote per ten-second window. Frame counts are additive, rates are not.
export function summarizePairs(pairs) {
  assert(pairs.length>0);
  const webModelMs = median(pairs.map(p=>p.web.boot.modelMs));
  const nativeModelMs = median(pairs.map(p=>p.native.boot.modelMs));
  const windows = [];
  for (const [index,name] of scenarios.entries()) {
    for (const build of ['web','native']) {
      const samples = pairs.map(p=>p[build].samples[index]);
      const row = {name,build};
      for (const key of ['fps','cpu','pssMiB']) row[key] = +median(samples.map(s=>s[key])).toFixed(2);
      if (samples.every(s=>s.presentation)) {
        row.presentedFps = +median(samples.map(s=>s.presentation.fps)).toFixed(2);
        if (samples.every(s=>s.fullPresentation)) {
          row.fullWindowFps = +median(samples.map(s=>s.fullPresentation.fps)).toFixed(2);
        }
        if (samples.every(s=>s.presentation.syncEndNs)) {
          row.syncStartHz = +median(samples.map(s=>1e9/s.presentation.syncStartNs)).toFixed(2);
          row.syncEndHz = +median(samples.map(s=>1e9/s.presentation.syncEndNs)).toFixed(2);
        }
      }
      for (const key of ['jank','ui','missed']) row[key] = samples.reduce((sum,s)=>sum+s[key],0);
      const actions = samples.flatMap(s=>s.responseMs || []);
      if (actions.length) row.responseMs = +median(actions).toFixed(2);
      windows.push(row);
    }
  }
  return {webModelMs,nativeModelMs,modelSpeedup:+(webModelMs/nativeModelMs).toFixed(2),
    photoMs:median(pairs.map(p=>p.native.boot.previewDrawMs)),
    liveMs:median(pairs.map(p=>p.native.boot.doneMs)),windows};
}

// All counters in /proc/stat and /proc/<pid>/stat use the same clock ticks.
async function main() {
  const {values} = parseArgs({options:{
    runs:{type:'string',default:'3'},
    output:{type:'string',default:'app/build/android9-comparison'},
    verify:{type:'boolean',default:false},
    presentation:{type:'boolean',default:false},
    'full-presentation':{type:'boolean',default:false},
    'window-stats':{type:'boolean',default:false},
  }});
  const runs = Number(values.runs);
  const full = values['full-presentation'];
  assert(!full || values.presentation,'Use --full-presentation with --presentation');
  assert(Number.isInteger(runs) && runs>=1 && runs<=10,'Choose 1–10 pairs');
  const dir = resolve(values.output);
  assert(values.verify, 'Use --verify with saved pairs. For new measurements run native-perf.mjs.');
  const pairs = [];
  for (let i=1;i<=runs;i++) {
    const webFile = join(dir,'web'+i+'.json');
    const nativeFile = join(dir,'native'+i+'.json');
    const reference = read(webFile), native = read(nativeFile);
    verifyPair(reference,native,values.presentation,values['window-stats'],full);
    pairs.push({web:reference,native:{boot:native.boots[0],samples:native.samples}});
    console.log('Verified pair',i);
  }
  const {windows,...startup} = summarizePairs(pairs);
  console.log('Median startup times and model-only speedup',startup);
  console.table(windows);
  if (pairs.every(pair=>pair.web.samples.some(s=>s.panelTrace))) console.table(panelBreakdown(pairs));
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().catch(error=>{console.error(error.message);process.exitCode=1;});
}
