// Offline verification must never touch a connected device.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { panelBreakdown, summarizePairs, verifyPair } from './compare-android9.mjs';
import {observe} from './android9-live-perf.mjs';
import { fullPowerPresentation, fullPresentation, panelPresentations, presentationStats, verifyWindowStats } from './android9-presentation.mjs';

const end = 8e9;
const stamps = [0, 4e9, 6e9, 6.5e9, 6.5e9, 7e9, 7.5e9, end, 8.1e9, '9223372036854775807'];
const history = list => ['16666666',...list.map(ns => `0\t${ns}\t0`)].join('\n');
// A slower first eight seconds and a fast tail cannot be summarized by the tail alone.
const powerStart = 10e9, powerEnd = 20e9;
const powerTimes = Array.from({length:181},(_,i)=>powerStart-1e9+i*50e6)
  .concat(Array.from({length:81},(_,i)=>powerStart+8050e6+i*25e6));
const powerHistory = [1650,3300,4950,6600,8250,10150].map(ms=>{
  const t = powerTimes.filter(ns=>ns<=powerStart+ms*1e6).slice(-122);
  return history([...t,t.at(-1),'9223372036854775807']);
});
const powerSample = {powerStart,powerEnd,powerHistory};
const full = fullPowerPresentation(powerSample);
assert.equal(full.frames,239);
assert.equal(full.fps,23.9);
assert.equal(full.offsetsNs[0],0);
assert.equal(full.offsetsNs.at(-1),9975e6);
assert.equal(presentationStats(powerHistory.at(-1),powerEnd,null,null,2).fps,39.5);
assert.throws(()=>fullPowerPresentation({...powerSample,powerStart:8e9}),/Missing start/);
assert.throws(()=>fullPowerPresentation({...powerSample,powerEnd:21e9}),/Missing end/);
assert.throws(()=>fullPowerPresentation({...powerSample,powerHistory:powerHistory.map((raw,i)=>
  i===2 ? history([14e9,14.5e9]) : raw)}),/No overlap/);
// 60 Hz layer with one missed refresh outside the trailing sample and one
// three-period gap. Count unique presentations, even across all six dumps.
const movingTimes = Array.from({length:680},(_,i)=>i-20)
  .filter(i=>![42,180,181].includes(i)).map(i=>powerStart+Math.round(i*1e9/60));
const motionHistory = [1650,3300,4950,6600,8250,10150].map(ms=>{
  const t = movingTimes.filter(ns=>ns<=powerStart+ms*1e6).slice(-125);
  return history([...t,t.at(-1),'9223372036854775807']);
});
const moving = fullPresentation(motionHistory,powerStart,powerEnd,1);
assert.equal(moving.frames,597);
assert.equal(moving.fps,59.7);
assert.equal(moving.longIntervals,2);
assert.equal(fullPresentation(motionHistory,powerStart,powerEnd,2).longIntervals,1);
assert.equal(presentationStats(motionHistory.at(-1),powerEnd).longIntervals,0);
assert.throws(()=>fullPresentation(motionHistory,powerStart,powerEnd,0),/Invalid display cadence/);
assert.throws(()=>fullPresentation(motionHistory.slice(1),powerStart,powerEnd,1),/Missing layer/);
// The tail must still independently pass, even if full-window history is available.
assert.throws(()=>presentationStats(history([]),end),/frames=0, spanMs=0, ageMs=none/);
assert.throws(()=>presentationStats(history([6e9,7e9,7.75e9]),end),/ageMs=250/);
assert.throws(()=>presentationStats(history([6.6e9,7e9,8e9]),end),/spanMs=1400/);
assert.equal(presentationStats(history([6.5e9,7e9,8e9]),end).frames,3);
const display = presentationStats(history(stamps), end);
const thirty = history(Array.from({length:60},(_,i)=>6e9+i*33333332));
assert.equal(presentationStats(thirty,end).longIntervals,59);
assert.equal(presentationStats(thirty,end,null,null,2).longIntervals,0);
const interrupted = thirty.split('\n').filter((_,i)=>i!==30).join('\n');
assert.equal(presentationStats(interrupted,end,null,null,2).longIntervals,1);
assert.throws(()=>presentationStats(thirty,end,null,null,0),/cadence/);
assert.deepEqual(display,{periodNs:16666666,spanNs:2e9,frames:5,duplicates:1,
  fps:2,longIntervals:4,longestMs:500});
assert.throws(()=>presentationStats(history([0,1,2,3]),end));
assert.throws(()=>presentationStats(history([6e9,7e9,6.5e9,end]),end));
assert.throws(()=>presentationStats(history([6e9,7e9,7.5e9]),end));
assert.throws(()=>presentationStats(history(['bad']),end));
assert.throws(()=>presentationStats('16666666',end));
const startSync = 'present fences are used\nmPeriod: 20000000 ns (50.000 fps; skipCount=0)\nmPhase: -23 ns';
const endSync = 'mPeriod: 25000000 ns (40.000 fps; skipCount=0)';

// The on-device observer may only query the selected foreground package.
function passiveRun({changed=false, missing=false, duplicate=false, focus=true, memoryPid=51}={}) {
  const pkg='com.havalh6.impulsenative';
  const layer=pkg+'/'+pkg+'.NativeHomeActivity#0';
  let gfx=0, latency=0;
  return observe(['--serial','unit'], (program, args) => {
    assert.equal(program,'adb');
    assert.deepEqual(args.slice(0,3),['-s','unit','shell']);
    switch (args.slice(3).join(' ')) {
      case 'getprop ro.build.version.sdk': return '28';
      case 'dumpsys window windows': return focus ? 'mCurrentFocus=Window{123 u0 '+pkg+'/.NativeHomeActivity}' : '';
      case 'dumpsys SurfaceFlinger --list': return '123 '+layer+'\n'+layer+(duplicate ? '\n'+layer : '');
      case 'dumpsys SurfaceFlinger --dispsync': return gfx ? endSync : startSync;
      case 'dumpsys gfxinfo '+pkg: {
        const index=gfx++;
        return ['Uptime: '+(10000+10000*index)+' Realtime: 29000',
          '** Graphics info for pid 51 ['+pkg+'] **',
          'Stats since: '+(changed ? index+1 : 1)+'ns',
          'Total frames rendered: '+(33+599*index),
          'Number Frame deadline missed: '+(8+index)].join('\n');
      }
      case 'dumpsys SurfaceFlinger --latency '+layer:
        return motionHistory[missing ? 0 : latency++];
      case 'dumpsys meminfo '+pkg:
        return '** MEMINFO in pid '+memoryPid+' ['+pkg+'] **\n TOTAL: 131072 TOTAL SWAP PSS: 0';
      default: assert.fail('Unexpected device operation');
    }
  },async()=>{});
}
assert.deepEqual(await passiveRun(), {target:'home',elapsedMs:10000,rendered:599,missed:1,
  syncStartHz:50,syncEndHz:40,launcherPssMiB:128,
  presentation:{frames:597,fps:59.7,longIntervals:2,refreshPeriodNs:16666666}});
assert.equal((await passiveRun({missing:true})).presentation,null);
await assert.rejects(passiveRun({focus:false}),/foreground/);
await assert.rejects(passiveRun({duplicate:true}),/one activity layer/);
await assert.rejects(passiveRun({changed:true}),/restarted/);
await assert.rejects(passiveRun({memoryPid:52}),/Memory sample/);
await assert.rejects(observe([],assert.fail),/serial/);
await assert.rejects(observe(['--serial','unit','--target','other'],assert.fail),/target/);

const scheduled = presentationStats(history(stamps), end, startSync, endSync);
assert.deepEqual(scheduled,{...display,syncStartNs:20e6,syncEndNs:25e6});
for (const bad of [undefined,'mPeriod: 0 ns','mPeriod: 25000001 ms','mPhase: 42 ns']) {
  assert.throws(()=>presentationStats(history(stamps), end, startSync, bad), /DispSync/);
}

const evidence = JSON.parse(readFileSync(new URL('../docs/engineering/performance-android-9-native.json', import.meta.url)));
const idle = {name:'idle',windowMs:{samples:0,dropped:0,overBudget:0,budgetMs:16.666665}};
verifyWindowStats(idle);
assert.throws(()=>verifyWindowStats({...idle,name:'orbit'}),assert.AssertionError);
assert.throws(()=>verifyWindowStats({name:'drive'}),assert.AssertionError);
assert.throws(()=>verifyWindowStats({name:'idle',windowMs:{...idle.windowMs,overBudget:1}}),assert.AssertionError);
const peak = {total:18,layout:2,draw:3,sync:2,commands:7,swap:2,unknownDelay:1,input:0,animation:1};
const panels = {name:'panels',windowMs:{samples:11,overBudget:10,budgetMs:16,dropped:0,
  ...Object.fromEntries(Object.entries(peak).map(([key,max])=>[key,{p50:0,p90:max,p99:max,max}])),
  outsidePanels:{samples:1,overBudget:0}},
  panelTrace:Array.from({length:10},()=>({windowMs:{samples:1,overBudget:1,peak:{...peak}}}))};
verifyWindowStats(panels);
const actions = Array.from({length:10},(_,i)=>({
  card:['range','power','climate','consumption','driving'][i>>1],open:i%2===0,startedNs:(i+1)*1e9,
}));
function stampsFor({startedNs:t}) {
  return [t-1,t+17e6,t+17e6,t+34e6,t+68e6,t+351e6];
}
const snapshots = Array.from({length:5},(_,i)=>history(actions.slice(2*i,2*i+2).flatMap(stampsFor)));
const sequence = {name:'panels',panelTrace:actions,panelLayers:snapshots,syncStart:startSync,syncEnd:endSync};
const visible = panelPresentations(sequence);
assert.deepEqual(visible.clock,{syncStartNs:20e6,syncEndNs:25e6});
assert.equal(visible.result.length,10);
for (const result of visible.result) {
  assert.deepEqual(result,{periodNs:16666666,frames:3,duplicates:1,firstMs:17,spanMs:51,longestMs:34,longIntervals:1});
}
const pending = structuredClone(sequence);
pending.panelLayers[0]=history(['9223372036854775807']);
assert.throws(()=>panelPresentations(pending),/Missing panel presentation/);
pending.panelLayers[1]=history(actions.slice(0,4).flatMap(stampsFor));
assert.deepEqual(panelPresentations(pending),visible);
for (const corrupt of [
  s=>s.panelTrace[2].startedNs=s.panelTrace[1].startedNs+300e6,
  s=>s.panelTrace[1].card='climate',s=>s.panelTrace[2].open=false,
  s=>s.panelLayers.pop(),s=>delete s.panelLayers[3],s=>delete s.syncStart,
]) {
  const changed=structuredClone(sequence);
  corrupt(changed);
  assert.throws(()=>panelPresentations(changed));
}
for (const corrupt of [
  s=>s.windowMs.outsidePanels.samples++,s=>s.windowMs.outsidePanels.overBudget++,
  s=>delete s.panelTrace[2].windowMs.peak.commands,s=>delete s.panelTrace[5].windowMs,
  s=>s.panelTrace[7].windowMs.peak.total=14,s=>s.panelTrace[9].windowMs.peak.draw=4
]) {
  const sample = structuredClone(panels);
  corrupt(sample);
  assert.throws(()=>verifyWindowStats(sample),assert.AssertionError);
}
function checkLampPairs(samples) {
  assert.equal(samples.length, 8);
  for (const [i, row] of samples.entries()) {
    assert.equal(row.rep, 1 + Math.floor(i / 2));
    assert.equal(row.streakEnabled, (row.rep + i) % 2 === 0);
    assert.equal(row.name, 'orbit');
    assert(row.elapsedMs >= 4900 && row.elapsedMs < 5500);
    assert(row.frames > 0 && Math.abs(row.fps - 1000 * row.frames / row.elapsedMs) < .01);
    assert(row.cpu > 0 && row.pssMiB > 0 && row.missed >= 0);
    const {spanNs, frames, fps} = row.presentation;
    assert(spanNs >= 1.5e9 && spanNs <= 2e9 && frames > 2);
    assert(Math.abs(fps - 1e9 * (frames - 1) / spanNs) < .01);
  }
}
const lamps = evidence.lampValidation.samples;
checkLampPairs(lamps);
assert.throws(() => checkLampPairs(lamps.slice(0, -1)), assert.AssertionError);
assert.throws(() => checkLampPairs(lamps.map(s => ({...s, streakEnabled:true}))), assert.AssertionError);
assert.throws(() => checkLampPairs(lamps.map(s => ({...s, presentation:{...s.presentation, fps:0}}))), assert.AssertionError);
const withPresentation = ['presentationValidation', 'dashboardValidation', 'glowValidation'];
for (const name of ['verificationPair', 'textureValidation', 'motionValidation', ...withPresentation]) {
  const sample = evidence[name];
  assert(sample, 'Missing comparison ' + name);
  verifyPair(sample.web, sample.native, withPresentation.includes(name));
}
{
  const {web,native} = structuredClone(evidence.presentationValidation);
  const checkFull = () => verifyPair(web,native,true,false,true);
  assert.throws(checkFull, /full presentation/);
  for (const run of [web,native]) for (const sample of run.samples.slice(1,4)) {
    sample.presentation = presentationStats(motionHistory.at(-1),powerEnd);
    sample.fullPresentation = structuredClone(moving);
  }
  checkFull();
  const windows = summarizePairs([{web,native:{boot:native.boots[0],samples:native.samples}}]).windows;
  assert.equal(windows.filter(w=>w.fullWindowFps===moving.fps).length,6);
  for (const alter of [
    sample => { delete sample.fullPresentation; },
    sample => { sample.fullPresentation.fps++; },
    sample => { sample.fullPresentation.durationNs = 2e9; },
    sample => { sample.fullPresentation.offsetsNs[1] = sample.fullPresentation.offsetsNs[0]; },
    sample => { sample.fullPresentation.periodNs++; },
    sample => { sample.fullPresentation.longIntervals++; },
  ]) {
    const copy = structuredClone(web);
    alter(copy.samples[2]);
    assert.throws(() => verifyPair(copy,native,true),assert.AssertionError);
  }
}
function checkRestarts(boots) {
  assert.equal(boots.length, 3);
  for (const boot of boots) {
    assert(boot.dashboardMs > 0 && boot.dashboardMs <= boot.previewDrawMs);
    assert(boot.previewMs > 0 && boot.previewMs <= boot.previewDrawMs && boot.previewDrawMs < boot.doneMs);
    assert(boot.modelMs > 0 && boot.modelMs <= boot.doneMs);
  }
}
for (const key of ['motionValidation', ...withPresentation]) {
  const {resume, ssimRGB} = evidence[key];
  assert(resume.complete);
  checkRestarts(resume.boots);
  for (const name of ['preview', 'live', 'third']) {
    assert(Number.isFinite(ssimRGB[name]) && ssimRGB[name] >= 0 && ssimRGB[name] <= 1);
  }
}
const overlap = evidence.startupOverlap;
assert.deepEqual(overlap.sequence, ['pre','post','pre','post','pre','post']);
assert.notEqual(overlap.pre.sha256, overlap.post.sha256);
for (const arm of [overlap.pre, overlap.post]) {
  assert.match(arm.sha256, /^[0-9a-f]{64}$/);
  checkRestarts(arm.boots);
}
const badRestarts = structuredClone(overlap.post.boots);
badRestarts[1].previewDrawMs = badRestarts[1].doneMs + 1;
assert.throws(() => checkRestarts(badRestarts), assert.AssertionError);
assert.throws(() => checkRestarts(overlap.pre.boots.slice(1)), assert.AssertionError);
const {cadence} = evidence.motionValidation;
assert.deepEqual(cadence.map(c => c.driving), [false, true, false]);
assert(cadence.every(c => c.displayHz > 0 && (c.driving ? c.frames > 0 : c.frames === 0)));
function checkCadenceArchive({rounds,summary,resume,motionPath,coverage,travel}) {
  assert.equal(rounds.length,2);
  for (const {web,native} of rounds) {
    verifyPair(web,native,true);
    for (const side of [web,native]) for (const row of side.samples.slice(1,4)) {
      assert(row.presentation.syncStartNs > 0 && row.presentation.syncEndNs > 0);
    }
  }
  const inputs = rounds.map(({web,native}) => ({web,native:{boot:native.boots[0],samples:native.samples}}));
  assert.deepEqual(summarizePairs(inputs),summary);
  assert(resume.previewDrawMs < resume.captureStartMs && resume.captureStartMs <= resume.captureEndMs
    && resume.captureEndMs < resume.modelDisplayedMs && resume.modelDisplayedMs < resume.liveCaptureEndMs);
  assert.match(resume.rgbSha256.saida,/^[a-f0-9]{64}$/);
  assert.equal(resume.rgbSha256.saida,resume.rgbSha256.foto);
  for (const score of [resume.ssim.preview,resume.ssim.live]) {
    assert(score > resume.ssim.beforeDrag && score > .99 && score <= 1);
  }
  assert.deepEqual(motionPath.map(row=>row.model),['phev34','hev','phev19','gt']);
  for (const row of motionPath) {
    assert(row.pinchFrames > 0 && row.pinchFirstSubmitMs >= 0 && Math.abs(row.pinch - 2/3) < .005);
    const ratios = travel.models[row.model].pinch.radiusRatio;
    assert(Math.abs(ratios[0]-ratios[1]) < .005);
  }
  const passes = new Set(coverage.validation.flatMap(batch=>batch.passed));
  assert.equal(passes.size,coverage.emulatorChecks);
  assert(coverage.validation.every(batch=>batch.failed.every(mode=>passes.has(mode))));
}
const archive = evidence.displayCadence;
checkCadenceArchive(archive);
const current = evidence.storageGrantValidation;
checkCadenceArchive(current);
function checkScissorExperiment({rows,images,repeat,control,clip}) {
  assert.deepEqual(rows.map(row=>row.variant),[
    'control','clip','clip','control','control','clip',
    'clip','control','control','clip','clip','control',
  ]);
  assert.notEqual(control.app,clip.app);
  for (const row of rows) {
    assert.equal(row.name,'xray');
    assert(row.elapsedMs >= 9900 && row.elapsedMs <= 10500);
    assert(row.presentation.fps > 0 && row.presentation.syncStartNs > 0 && row.presentation.syncEndNs > 0);
    verifyWindowStats(row);
  }
  for (const [variant,totals] of Object.entries({control,clip})) {
    const samples = rows.filter(row=>row.variant===variant);
    for (const k of ['ui','missed','jank']) assert.equal(totals[k],samples.reduce((n,r)=>n+r[k],0));
    assert.equal(totals.p90SwapMax,+Math.max(...samples.map(r=>r.windowMs.swap.p90)).toFixed(3));
  }
  for (const trim of ['phev34','phev19','hev','gt']) {
    for (const view of ['low','full','left','right','ortho','edge']) {
      const key = trim+'-'+view+'.png';
      assert(images[key]?.bright > 0);
      assert.equal(images[key].src,repeat[key].src);
      for (const pair of [images[key],repeat[key]]) {
        assert.equal(pair.count === 0,pair.src === pair.dst);
        assert(pair.count >= pair.threshold && pair.threshold >= 0 && pair.maximum <= 255);
      }
    }
  }
}
const latest = evidence.nativeInterfaceValidation;
checkCadenceArchive(latest);
for (const {web,native} of latest.rounds) verifyPair(web,native,true,true);
assert.equal(latest.initialization.runs.length,6);
assert.deepEqual(latest.battery.map(row=>row.trim).sort(),['gt','hev','phev19','phev34']);
assert(latest.battery.every(row=>row.litPixelsAt0===0 && row.litPixelsAt15>0 &&
  row.litPixelsAt100>row.litPixelsAt15 && row.regenerationFrames>1));
assert(latest.initialization.runs.every(r=>r.confirmedLatest && r.invalidRejected));
assert.notEqual(latest.initialization.appSha256,latest.sha256.app);
assert(!latest.initialization.priorAttempt.confirmedLatest);
checkScissorExperiment(latest.xrayExperiment);
function verifyOrbitRun({orbit,initialization,diagrams,sha256,travel}) {
  assert.equal(orbit.previousSha256, latest.sha256.app);
  assert.notEqual(initialization.appSha256, sha256.app);
  assert.equal(initialization.runs.length, 4);
  for (const run of initialization.runs) {
    assert.deepEqual(run.steps, ['fresh','plate-editor','plate-back','rejected-invalid','confirmed-latest']);
    assert.match(run.logSha256, /^[a-f0-9]{64}$/);
  }
  assert.deepEqual(Object.keys(orbit.models).sort(), ['gt','hev','phev19','phev34']);
  for (const [name, model] of Object.entries(orbit.models)) {
    for (const axis of ['drag','tilt']) {
      const {before,current} = model[axis];
      for (const row of [before,current]) {
        assert(Number.isInteger(row.frames) && Number.isInteger(row.through99));
        assert(row.frames >= row.through99 && row.through99 > 0);
        assert(row.peakDegrees >= row.peakDegrees99 && row.peakDegrees99 >= 0);
      }
      if (axis === 'drag') {
        const {web,native} = travel.dragSamples[name];
        assert.equal(current.through99, Math.max(web.framesTo99, native.framesTo99));
      }
    }
  }
  for (const type of ['phev19', 'phev34', 'hev']) for (let state = 0; state < 3; state++) {
    assert.match(diagrams.hashes[type+'-'+state], /^[a-f0-9]{64}$/);
  }
  assert.equal(new Set(Object.values(diagrams.hashes)).size, 9);
  assert.equal(diagrams.motion.length, 8);
  assert.equal(diagrams.motion.filter(row=>row.moving).length, 4);
  for (const row of diagrams.motion) assert.equal(row.first !== row.last, row.moving);
}
const orbitRun = evidence.orbitValidation;
checkCadenceArchive(orbitRun);
for (const {web,native} of orbitRun.rounds) verifyPair(web,native,true,true);
verifyOrbitRun(orbitRun);

function verifyPacingExperiment(experiment) {
  const {runs, enabled, disabled} = experiment;
  assert.equal(runs.length, 12);
  for (const [i,r] of runs.entries()) {
    const p = r.presentation;
    assert.equal(r.trial,i+1);
    assert(p.spanNs >= 1.5e9 && p.frames > 2 && p.syncStartNs > 0 && p.syncEndNs > 0);
    assert.equal(p.fps, +(1e9*(p.frames-1)/p.spanNs).toFixed(2));
    assert(Math.abs(r.elapsedMs-10000) < 500 && r.frames > 0 && r.ui > 0);
    for (const count of [r.prior, r.deferred, r.skipped, r.missed, r.jank]) {
      assert(Number.isInteger(count) && count >= 0);
    }
    if (!r.enabled) assert.equal(r.prior+r.deferred, 0);
  }
  for (const [flag,summary] of [[false,disabled],[true,enabled]]) {
    const rows = runs.filter(r=>r.enabled===flag);
    assert.equal(rows.length,6);
    const sum = key => rows.reduce((n,r)=>n+r[key],0);
    const median = fn => {
      const values = rows.map(fn).sort((a,b)=>a-b);
      return +((values[2]+values[3])/2).toFixed(3);
    };
    assert.deepEqual(summary, {
      interventionsBefore: sum('prior'), during: sum('deferred'),
      missed: sum('missed'), jank: sum('jank'), ui: sum('ui'),
      fps: median(r=>r.presentation.fps), hz: median(r=>1e9/r.presentation.syncEndNs),
      cpu: median(r=>r.cpu), cpuMsPerSubmit: median(r=>r.cpu*r.elapsedMs/100/r.frames),
      pssMiB: median(r=>r.pssMiB), maxSwap90: Math.max(...rows.map(r=>r.swap90)),
    });
  }
}
function verifyPacedPreview(report) {
  const {pacing,sha256} = report;
  const {candidate, initial, excludedBuild, excludedGraphs} = pacing;
  const builds = [initial, candidate, excludedBuild, excludedGraphs, sha256];
  assert.equal(new Set(builds.map(b=>b.app)).size, builds.length);
  for (const build of builds) for (const key of ['app','test']) assert.match(build[key], /^[0-9a-f]{64}$/);
  assert.equal(excludedGraphs.failed,'graphs');
  assert.deepEqual(excludedGraphs.recheck, {app:sha256.app, test:sha256.test});
  verifyPacingExperiment(initial);
  verifyPacingExperiment(candidate);
  assert.deepEqual(initial.runs.map(r=>r.enabled),candidate.runs.map(r=>!r.enabled));
  verifyWheelAndMotion(report);
}

function verifyWheelAndMotion({wheelFit, wheelFormats, travel, rounds}) {
  for (const {native} of rounds) for (const row of native.samples) {
    for (const v of [row.deferredBefore, row.deferredFrames]) assert(Number.isInteger(v) && v>=0);
    if (row.name!=='xray') assert.equal(row.deferredFrames,0);
  }
  for (const [model,paths] of Object.entries(travel.models)) {
    const {web,native} = travel.dragSamples[model];
    assert.equal(paths.drag.byFrame.through99,Math.max(web.framesTo99,native.framesTo99));
    for (const motion of [paths.drag,paths.tilt]) {
      const m = motion.byFrame;
      assert(m.frames>=m.through99 && m.through99>0 && m.peakDegrees>=m.peakDegrees99 && m.peakDegrees99>=0);
    }
  }
  const {count,distinctMm,minimumMm,maximumMm,catalogBytes,catalogSha256,offline} = wheelFit;
  assert.equal(count,26);
  assert(distinctMm>1 && distinctMm<=count && distinctMm<=maximumMm-minimumMm+1);
  assert(catalogBytes>0 && offline.files>=count);
  assert.match(catalogSha256,/^[a-f0-9]{64}$/);
  for (const k of ['matrix','outerZ','halfSpan','centerRayZ']) {
    assert(offline.delta[k]>=0 && offline.delta[k]<2e-5);
  }
  const {pixels,changedBetweenFormats,changedFromStock,externalBufferRejected} = wheelFormats;
  assert.equal(pixels,960*360);
  assert(changedFromStock>=50 && changedFromStock<=pixels);
  assert(changedBetweenFormats>=0 && changedBetweenFormats<=Math.max(10,Math.floor(changedFromStock/100)));
  assert.equal(externalBufferRejected,true);
}
const paced = evidence.nativeXrayPacing;
checkCadenceArchive(paced);
for (const {web,native} of paced.rounds) verifyPair(web,native,true,true);
verifyPacedPreview(paced);
for (const spoil of [
  d => { d.pacing.initial.runs.pop(); },
  d => { d.pacing.candidate.runs.find(r=>!r.enabled).prior++; },
  d => { d.pacing.candidate.enabled.missed++; },
  d => { d.pacing.candidate.disabled.cpuMsPerSubmit++; },
  d => { d.pacing.initial.runs[0].presentation.fps++; },
  d => { d.pacing.excludedGraphs.recheck.app=d.pacing.excludedGraphs.app; },
  d => { d.rounds[0].native.samples.find(s=>s.name==='drive').deferredFrames++; },
  d => { d.wheelFormats.changedBetweenFormats=d.wheelFormats.changedFromStock; },
  d => { d.wheelFit.distinctMm=1; },
  d => { d.wheelFit.offline.delta.centerRayZ=.05; },
  d => { d.wheelFormats.externalBufferRejected=false; },
  d => { d.travel.models.phev34.drag.byFrame.through99++; },
]) {
  const invalid = structuredClone(paced);
  spoil(invalid);
  assert.throws(()=>verifyPacedPreview(invalid), assert.AssertionError);
}

function verifyPanelRuns({summary, trials}, final) {
  assert.equal(summary.length, 2);
  assert.deepEqual(trials.map(t=>t.run), [1,2,3,4,5,6,7,8]);
  assert.deepEqual(trials.map(t=>t.candidate), [false,true,true,false,true,false,false,true]);
  for (const key of ['app','test']) {
    assert.equal(summary[0][key], paced.sha256[key]);
    assert.equal(new Set([summary[0][key],summary[1][key],final[key]]).size, 3);
    assert.match(summary[1][key], /^[0-9a-f]{64}$/);
  }
  for (const {sample,boot} of trials) {
    assert.equal(sample.name,'panels');
    assert.equal(sample.responseMs.length,10);
    assert(sample.responseMs.every(v=>Number.isFinite(v) && v>0));
    assert(boot.doneMs>boot.previewDrawMs && boot.previewDrawMs>0 && boot.modelMs>0);
    assert(sample.ui>0 && sample.jank>=0 && sample.missed>=0 && sample.jank<=sample.ui && sample.missed<=sample.ui);
    verifyWindowStats(sample);
  }
  function middle(values) {
    const ordered = values.slice().sort((a,b)=>a-b);
    const i = ordered.length/2;
    return +((ordered[i-1]+ordered[i])/2).toFixed(3);
  }
  for (const [index, values] of summary.entries()) {
    const runs = trials.filter(t=>t.candidate===Boolean(index));
    const samples = runs.map(t=>t.sample);
    const responses = samples.flatMap(s=>s.responseMs);
    assert.equal(values.allMs,middle(responses));
    assert.equal(values.openMs,middle(responses.filter((v,i)=>i%2===0)));
    assert.equal(values.closeMs,middle(responses.filter((v,i)=>i%2===1)));
    for (const key of ['cpu','pssMiB']) assert.equal(values[key], middle(samples.map(s=>s[key])));
    for (const key of ['ui','jank','missed']) assert.equal(values[key], samples.reduce((sum,s)=>sum+s[key],0));
    for (const [label,key] of [['photoMs','previewDrawMs'],['modelMs','modelMs'],['liveMs','doneMs']]) {
      assert.equal(values[label], middle(runs.map(t=>t.boot[key])));
    }
    assert.equal(values.windowP90, middle(samples.map(s=>s.windowMs.total.p90)));
  }
}

function verifyImportedPreview(report) {
  const {wheelFit, wheelFormats:f, imported, panelExperiment, sha256} = report;
  verifyWheelAndMotion(report);
  verifyPanelRuns(panelExperiment,sha256);
  assert.equal(wheelFit.catalogSha256,paced.wheelFit.catalogSha256);
  assert.deepEqual(wheelFit.offline,paced.wheelFit.offline);
  assert.deepEqual(Object.keys(imported.decoderBytes).sort(),['arm64-v8a','armeabi-v7a','x86','x86_64']);
  assert(Object.values(imported.decoderBytes).every(v=>Number.isSafeInteger(v) && v>0));
  for (const m of [imported,imported.repeat]) {
    assert.equal(m.files,27);
    assert.equal(m.files,wheelFit.offline.files);
    assert(m.maxTransformDelta>=0 && m.maxTransformDelta<2e-5);
    assert(m.maxDepthDelta>=0 && m.maxDepthDelta<2e-5);
    assert(m.medianMs>0 && m.medianMs<=m.maxMs && Number.isFinite(m.maxMs));
  }
  for (const pixels of [f.catalogVsBinaryPixels, f.catalogVsTextPixels]) {
    assert(Number.isSafeInteger(pixels) && pixels>=0 && pixels<=Math.max(10,Math.floor(f.changedFromStock/100)));
  }
  const close = (value,expected)=>assert(Math.abs(value-expected)<.001);
  close(f.binaryDepthMm,f.catalogDepthMm);
  close(f.textDepthMm,f.catalogDepthMm);
  close(f.modifiedDracoEighthDepthMm-f.modifiedDracoQuarterDepthMm,f.modifiedDracoDepthDeltaMm);
  close(f.modifiedDracoDepthDeltaMm,4.63896);
  close(f.uncompressed.shallowDepthMm-f.uncompressed.deepDepthMm,f.uncompressed.deltaMm);
  close(f.uncompressed.deltaMm,10.16);
}
const importedPreview = evidence.nativeRimImport;
checkCadenceArchive(importedPreview);
for (const {web,native} of importedPreview.rounds) verifyPair(web,native,true,true);
verifyImportedPreview(importedPreview);
for (const spoil of [
  d => { d.imported.files--; },
  d => { d.imported.maxTransformDelta=.01; },
  d => { d.imported.repeat.maxDepthDelta=.01; },
  d => { d.imported.medianMs=d.imported.maxMs+1; },
  d => { delete d.imported.decoderBytes['arm64-v8a']; },
  d => { d.wheelFormats.catalogVsTextPixels=d.wheelFormats.changedFromStock; },
  d => { d.wheelFormats.binaryDepthMm++; },
  d => { d.wheelFormats.modifiedDracoEighthDepthMm++; },
  d => { d.wheelFormats.uncompressed.deltaMm=0; },
  d => { d.panelExperiment.trials[0].candidate=true; },
  d => { d.panelExperiment.trials[2].sample.responseMs.pop(); },
  d => { d.panelExperiment.summary[1].openMs+=1; },
  d => { d.panelExperiment.summary[0].jank++; },
]) {
  const invalid = structuredClone(importedPreview);
  spoil(invalid);
  assert.throws(()=>verifyImportedPreview(invalid),assert.AssertionError);
}

function checkDriveTrials(experiment,hashes) {
  const {previous,morph,rings} = experiment.builds;
  assert.equal(previous.app,importedPreview.sha256.app);
  assert.equal(previous.test,importedPreview.sha256.test);
  assert.equal(rings.test,hashes.test);
  const versions = [previous,morph,rings,experiment.rejected,hashes];
  assert.equal(new Set(versions.map(r=>r.app)).size,5);
  for (const build of versions) for (const key of ['app','test']) assert.match(build[key],/^[0-9a-f]{64}$/);
  const missing = experiment.rejected.control.change19To22;
  assert.equal(missing.leftWheelPixels+missing.rightWheelPixels,0);
  for (const [key,order] of [['morph',['previous','morph','morph','previous']],
                             ['rings',['rings','previous','previous','rings']]]) {
    const {trials,summary} = experiment[key];
    assert.deepEqual(trials.map(t=>t.run),[1,2,3,4]);
    assert.deepEqual(trials.map(t=>t.version),order);
    for (const {sample,boot} of trials) {
      verifyWindowStats(sample);
      assert.equal(sample.name,'drive');
      const p = sample.presentation;
      assert(p.spanNs>=1.5e9 && p.spanNs<=2e9 && p.frames>2 && p.frames<=127);
      assert.equal(p.fps,+(1e9*(p.frames-1)/p.spanNs).toFixed(2));
      assert(boot.doneMs>boot.previewDrawMs && boot.previewDrawMs>0 && boot.modelMs>0);
    }
    for (const name of ['previous',key]) {
      const pair = trials.filter(t=>t.version===name);
      const total = fn=>pair.reduce((sum,t)=>sum+fn(t),0);
      const median = fn=>+(total(fn)/2).toFixed(3);
      const actual = {};
      for (const k of ['previewDrawMs','modelMs','doneMs']) actual[k]=median(t=>t.boot[k]);
      for (const k of ['cpu','pssMiB']) actual[k]=median(t=>t.sample[k]);
      for (const k of ['ui','missed','jank']) actual[k]=total(t=>t.sample[k]);
      actual.fps=median(t=>t.sample.presentation.fps);
      actual.windowP90=median(t=>t.sample.windowMs.total.p90);
      assert.deepEqual(actual,summary[name]);
    }
  }
}
function verifyTyrePreview(report) {
  const {tyreFit,experiment,sha256,imported,coverage} = report;
  verifyWheelAndMotion(report);
  checkDriveTrials(experiment,sha256);
  assert.equal(imported.files,27);
  assert(imported.maxTransformDelta>=0 && imported.maxTransformDelta<2e-5);
  assert(imported.maxDepthDelta>=0 && imported.maxDepthDelta<2e-5);
  assert(coverage.validation.some(r=>r.passed.includes('tyres')));
  for (const [trim,body] of Object.entries(tyreFit.bodies)) {
    assert.match(body.sourceSha256,/^[0-9a-f]{64}$/);
    assert.match(body.derivedSha256,/^[0-9a-f]{64}$/);
    assert.notEqual(body.sourceSha256,body.derivedSha256);
    assert.equal(body.originalMeshes,body.unchangedMeshes+body.tyreMeshes);
    assert.equal(body.tyreMeshes,trim==='gt'?3:2);
    assert.equal(body.groups,trim==='gt'?5:8);
    assert(body.innerTriangles>0 && body.innerTriangles<body.triangles);
    assert(body.ringVertices>0);
  }
  const difference = d=>{
    const result = [d.leftWheelPixels,d.rightWheelPixels,d.outsidePixels];
    assert(result.every(n=>Number.isSafeInteger(n) && n>=0));
    return result.reduce((a,b)=>a+b,0);
  };
  for (const run of [tyreFit.isolated,tyreFit.installed]) {
    assert.deepEqual(run.map(t=>t.trim),['phev34','gt']);
    for (const t of run) {
      const count=tyreFit.bodies[t.trim==='gt'?'gt':'hev'].groups;
      assert.deepEqual(t.counts,[count,count,count,count,count]);
      assert.equal(t.width,1920);
      assert.equal(t.height,720);
      assert.deepEqual(t.steps.map(d=>[d.from,d.to]),[[19,20],[20,21],[21,22]]);
      for (const d of [...t.steps,t.change19To22]) {
        assert(difference(d)>0 && d.leftWheelPixels>0 && d.rightWheelPixels>0);
        assert(d.outsidePixels<=Math.max(24,Math.floor((d.leftWheelPixels+d.rightWheelPixels)/4)));
      }
      assert(t.change19To22.leftWheelPixels>=24 && t.change19To22.rightWheelPixels>=24);
      assert(difference(t.changeOnReturn)<=Math.max(12,
        Math.floor((t.change19To22.leftWheelPixels+t.change19To22.rightWheelPixels)/20)));
      assert.deepEqual(t.normalResize.map(d=>d.diameter),[22,19]);
      for (const d of t.normalResize) {
        assert.equal(d.count,count);
        assert(difference(d)<=12);
      }
    }
  }
}
const tyrePreview = evidence.nativeTyreVariants;
function verifyBodyComparison({builds,bodies,frames,validation,trials,summary,initialTest,test,controls}) {
  for (const id of [initialTest,test,builds.base.sha256,builds.compact.sha256]) assert.match(id,/^[a-f0-9]{64}$/);
  assert.notEqual(test,initialTest);
  assert(builds.base.bytes>builds.compact.bytes);
  assert.deepEqual(controls,{original:builds.base.sha256,compact:builds.compact.sha256,
    baseRepeat:builds.base.sha256,compactRepeat:builds.compact.sha256});
  for (const [key,unused] of [['hev',2],['gt',18]]) {
    const body=bodies[key];
    assert(body.ok && body.originalBytes>body.optimizedBytes);
    assert.equal(body.originalBytes,tyrePreview.tyreFit.bodies[key].derivedBytes);
    assert.deepEqual(body.changed,[]);
    assert.deepEqual(body.unusedAccessors,[unused,0]);
  }
  for (const [key,count] of [['body',10],['tyres',18]]) {
    const group=frames[key];
    for (const result of [group.beforeAfter,group.baseRepeated,group.compactRepeated]) {
      assert.deepEqual(Object.keys(result.frames),Object.keys(group.beforeAfter.frames));
      const entries=Object.values(result.frames);
      assert.equal(entries.length,count);
      assert(entries.every(([visible,changed,peak])=>visible>0 && changed>=0 && changed<=visible && peak>=0 && peak<=255));
      assert.equal(result.visiblePixels,entries.reduce((sum,x)=>sum+x[0],0));
      assert.equal(result.differentPixels,entries.reduce((sum,x)=>sum+x[1],0));
      assert.equal(result.maxError,Math.max(...entries.map(x=>x[2])));
      assert.equal(result.visiblePixels,group.beforeAfter.visiblePixels);
    }
  }
  assert.equal(validation[0].test,initialTest);
  assert.equal(validation[1].test,test);
  assert.deepEqual(validation[0].failed,['lighting']);
  assert.deepEqual(validation[1].passed,['lighting']);
  assert.deepEqual(validation[1].failed,[]);
  assert.deepEqual(trials.map(t=>t.version),['compact','base','base','compact']);
  for (const {sample,boot} of trials) {
    verifyWindowStats(sample);
    assert.equal(sample.name,'drive');
    assert(boot.previewDrawMs>0 && boot.previewDrawMs<boot.doneMs);
    assert(boot.submittedMs<=boot.matchedMs && boot.matchedMs<=boot.doneMs);
    assert(boot.firstUpdateFromBufferUs<=boot.lastUpdateFromBufferUs && boot.lastUpdateFromBufferUs<=boot.matchFromBufferUs);
    assert.equal(sample.presentation.fps,+((sample.presentation.frames-1)*1e9/sample.presentation.spanNs).toFixed(2));
  }
  for (const version of ['base','compact']) {
    const pair=trials.filter(t=>t.version===version);
    const median=fn=>+((fn(pair[0])+fn(pair[1]))/2).toFixed(4);
    const actual={};
    for (const k of ['previewDrawMs','modelMs','submittedMs','matchedMs','doneMs']) actual[k]=median(t=>t.boot[k]);
    actual.toUpdateMs=median(t=>t.boot.firstUpdateFromBufferUs/1000);
    actual.toMatchMs=median(t=>t.boot.matchFromBufferUs/1000);
    for (const k of ['cpu','pssMiB']) actual[k]=median(t=>t.sample[k]);
    actual.fps=median(t=>t.sample.presentation.fps);
    assert.deepEqual(actual,summary[version]);
  }
}
const bodyComparison=evidence.nativeBodyCompaction;
verifyBodyComparison(bodyComparison);
function verifyGtSwitch(d) {
  const {sha256,cancellation,validation,gt,fit,resume,bodyComparison:images}=d;
  assert.equal(sha256.reference,tyrePreview.sha256.reference);
  assert.equal(images.reference.app,bodyComparison.builds.compact.sha256);
  assert.equal(Object.keys(images.frames).length,10);
  const rows=Object.values(images.frames);
  assert.equal(images.total.differentPixels,rows.reduce((sum,r)=>sum+r.differentPixels,0));
  assert.equal(images.total.visiblePixels,rows.reduce((sum,r)=>sum+r.visiblePixels,0));
  assert.equal(images.total.maxError,Math.max(...rows.map(r=>r.maxError)));
  assert(rows.every(r=>r.width===1920 && r.height===720 && r.visiblePixels>0));
  assert.notEqual(cancellation.failedApp,sha256.app);
  assert.deepEqual(cancellation.stages,['DONOR','BODY','RIM']);
  assert.equal(validation.modes.length,62);
  assert.equal(new Set(validation.modes).size,62);
  assert(validation.failedBeforeRetry.every(mode=>validation.modes.includes(mode)));
  assert.equal(d.camera.movements.length,60);
  for (const key of ['gt','phev34','phev19','hev']) {
    const records=d.camera.movements.filter(r=>r.model===key);
    assert.equal(new Set(records.map(r=>r.name)).size,15);
    assert(records.every(r=>r.nativeT99>0 && r.webT99>0 && r.peakPp>=r.meanPp && r.meanPp>=0));
    const [webRatio,nativeRatio]=d.camera.pinch[key];
    assert(Math.abs(nativeRatio-webRatio)<.005 && Math.abs(nativeRatio-2/3)<.005);
  }
  assert.deepEqual(d.openings.map(r=>r.trim),['phev34','gt','hev','phev19']);
  assert.equal(d.cadence.length,3);
  assert(d.cadence.every(c=>c.driving?c.frames>0:c.frames===0));
  for (const name of ['bodyframes','gtwheels','trimswap','tyres','rimmotion','catalog','orbitcamera'])
    assert(validation.modes.includes(name));
  assert.deepEqual(fit.map(r=>r.profile),['gt','phev34','gt-from-hev']);
  for (const t of fit) {
    const count=t.profile==='gt'?5:8;
    assert.deepEqual(t.counts,[count,count,count,count,count]);
    assert.deepEqual(t.steps.map(r=>r.from),[19,20,21]);
    for (const d of t.steps) assert(d.to===d.from+1 && d.leftWheelPixels>0 && d.rightWheelPixels>0);
    assert.deepEqual(t.normalResize.map(r=>r.diameter),[22,19]);
    for (const d of t.normalResize) assert(d.count===count &&
      d.outsidePixels+d.leftWheelPixels+d.rightWheelPixels<=12);
  }
  for (const axle of [gt.front,gt.rear]) {
    assert.equal(axle.length,4);
    assert(axle.every(n=>Number.isInteger(n) && n>=100));
  }
  assert(gt.outsideAlpha===0 && gt.outsideError<=1024 && gt.peak<=32 && gt.alphaPeak<=64);
  assert(resume.previewDrawMs<resume.captureStartMs && resume.captureEndMs<resume.modelDisplayedMs);
  assert.equal(resume.rgbSha256.saida,resume.rgbSha256.foto);
  assert(resume.ssim.preview===1 && resume.ssim.live>.99 && resume.ssim.beforeDrag<.99);
  assert.equal(d.rounds.length,1);
  const [{web,native}]=d.rounds;
  verifyPair(web,native,true,true);
  assert.deepEqual(d.summary,summarizePairs([{web,native:{boot:native.boots[0],samples:native.samples}}]));
}
verifyGtSwitch(evidence.nativeGtWheels);
function verifyGestureRuns({reference,baseline,gestures,motion,controls,rounds,summary}) {
  assert.match(reference,/^[a-f0-9]{64}$/);
  const builds = [baseline,gestures,motion,controls];
  assert.equal(new Set(builds.map(b=>b.sha256.app)).size,builds.length);
  for (const [i,{sha256,apkBytes,modes}] of builds.entries()) {
    for (const hash of [sha256.app,sha256.test]) assert.match(hash,/^[a-f0-9]{64}$/);
    assert(apkBytes>0);
    assert.equal(modes.length,[62,13,7,10][i]);
    assert.equal(new Set(modes).size,modes.length);
  }
  assert(gestures.modes.includes('orbitcamera') && gestures.modes.includes('eventorbit'));
  assert(motion.modes.includes('motionpath') && controls.modes.includes('statusconsole'));
  for (const build of [motion,controls]) {
    assert(build.modes.includes('ghostfallback'));
    assert.deepEqual(build.ghost.map(g=>g.trim),['hev','gt']);
    for (const g of build.ghost) {
      assert(g.solid>0 && g.solid===g.borrowed && g.borrowed===g.returned);
      assert(g.width===1920 && g.height===720 && g.shellPixels>0);
      assert(g.paintPixels>0 && g.paintPixels===g.paintRestored);
    }
  }
  const {width,height,damping,inputTraces,models}=motion.camera;
  assert.deepEqual([width,height,damping,inputTraces],[1920,720,.08,28]);
  assert.deepEqual(Object.keys(models),['phev34','hev','phev19','gt']);
  for (const rows of Object.values(models)) {
    assert.equal(Object.keys(rows).length,17);
    assert.deepEqual(rows.pinch,[.666667,.666667]);
    for (const [name,row] of Object.entries(rows)) {
      if (name==='pinch') continue;
      assert(row.nativeT99>0 && row.webT99>0 && row.peakPp>=row.meanPp && row.meanPp>=0);
    }
    for (const {byFrame,gaps} of [rows.drag,rows.dragRepeat,rows.tilt]) {
      assert(byFrame.through99===55 && byFrame.frames>=byFrame.through99);
      assert(byFrame.peakDegrees99>=0 && byFrame.peakDegrees99<=.00002);
      for (const gap of [gaps.web,gaps.native]) assert(gap.medianMs>0 && gap.maxMs>=gap.medianMs);
    }
  }
  assert.equal(rounds.length,1);
  const [{web,native}] = rounds;
  verifyPair(web,native,true,true);
  assert.deepEqual(summary,summarizePairs([{web,native:{boot:native.boots[0],samples:native.samples}}]));
}
// Legacy pairs carry totals only. New traces must match the destination and callback order on both arms.
{
  const pair = structuredClone(evidence.nativeGestureParity.rounds[0]);
  const cards = ['climate','consumption','driving','range','power'];
  for (const side of [pair.web,pair.native]) {
    const sample = side.samples.find(s=>s.name==='panels');
    sample.responseMs = cards.flatMap(()=>[17.5,25]);
    sample.panelTrace = sample.responseMs.map((secondMs,i)=>({
      card:cards[i>>1], open:i%2===0, dispatchMs:2, firstMs:10, secondMs,
    }));
  }
  verifyPair(pair.web,pair.native);
  const rows = panelBreakdown([pair]);
  assert.equal(rows.length,20);
  assert.deepEqual(rows[0],{card:'climate',open:true,build:'web',dispatchMs:2,waitFirstMs:8,
    betweenMs:7.5,responseMs:17.5});
  for (const spoil of [s=>delete s.panelTrace,s=>s.panelTrace[0].card='range',
    s=>s.panelTrace[1].open=true,s=>s.panelTrace[0].dispatchMs=11,
    s=>s.panelTrace[1].firstMs=99,s=>s.panelTrace[0].secondMs++]) {
    const bad = structuredClone(pair.native);
    spoil(bad.samples.find(s=>s.name==='panels'));
    assert.throws(()=>verifyPair(pair.web,bad),assert.AssertionError);
  }
}
verifyGestureRuns(evidence.nativeGestureParity);
function verifyPanelTiming({sha256,apkBytes,validation,motion,rounds,summary,panels,nativeHomeResume:resume},batchSizes,retried=[]) {
  const hashes = ['app','test','reference','nativeHome'];
  assert.equal(new Set(hashes.map(k=>sha256[k])).size,4);
  for (const k of hashes) {
    assert.match(sha256[k],/^[a-f0-9]{64}$/);
    assert(Number.isSafeInteger(apkBytes[k]) && apkBytes[k]>0);
  }
  assert.equal(sha256.reference,evidence.nativeGestureParity.reference);
  assert.equal(resume.sha256,sha256.nativeHome);
  assert.deepEqual(resume.crop,{x:580,y:58,width:1320,height:450});
  assert(0<resume.captureStartMs && resume.captureStartMs<resume.captureEndMs &&
    resume.captureEndMs<resume.lastCaptureEndMs);
  assert.match(resume.rgbSha256.saida,/^[a-f0-9]{64}$/);
  assert.notEqual(resume.rgbSha256['start-angle'],resume.rgbSha256.saida);
  assert.equal(resume.rgbSha256.saida,resume.rgbSha256.foto);
  assert(resume.ssim.beforeDrag<.98 && resume.ssim.preview===1 && resume.ssim.live>.99 && resume.ssim.live<=1);
  assert.match(motion.referenceTracesSha256,/^[a-f0-9]{64}$/);
  assert.equal(validation.modes.length,63);
  assert.deepEqual(new Set(validation.modes), new Set([...evidence.nativeGtWheels.validation.modes,'ghostfallback']));
  assert.deepEqual(validation.failedBeforeRetry,[...new Set(retried)]);
  assert.deepEqual(validation.batches.map(b=>b.requested),batchSizes);
  assert.equal(validation.batches.reduce((n,b)=>n+b.requested,0),validation.modes.length+retried.length);
  validation.batches.forEach(({date},i)=>{
    assert(Number.isFinite(Date.parse(date)) && (!i || Date.parse(date)>Date.parse(validation.batches[i-1].date)));
  });
  assert.deepEqual(Object.keys(motion.models),['phev34','hev','phev19','gt']);
  for (const model of Object.values(motion.models)) {
    for (const drag of [model.drag,model.dragRepeat]) {
      const {byFrame,cadence:c} = drag;
      assert(drag.nativeT99>0 && drag.webT99>0 && c.through99===byFrame.through99);
      assert(c.through99>0 && c.through99<=byFrame.frames);
      for (const k of ['syncStartNs','syncEndNs','periodNs','vsyncHz','probeHz','layerHz'])
        assert(Number.isFinite(c[k]) && c[k]>0);
      assert(c.presentations>2 && c.duplicates>=0 && c.skippedTotal>=0 && c.deferredTotal>=0);
      assert(c.submitMs.p99>=c.submitMs.p50 && c.submitMs.p50>0);
    }
    assert.deepEqual(model.pinch,[.666667,.666667]);
  }
  assert.equal(rounds.length,1);
  const [{web,native}] = rounds;
  verifyPair(web,native,true,true);
  const pairs=[{web,native:{boot:native.boots[0],samples:native.samples}}];
  assert.deepEqual(summarizePairs(pairs),summary);
  assert.deepEqual(panelBreakdown(pairs),panels);
}
function verifyPowerAndControls(record,retried=[]) {
  verifyPanelTiming(record,[10,13,1,39,...retried.map(()=>1)],retried);
  const {sha256,validation:{powerCaptures},motion} = record;
  for (const k of ['app','test','nativeHome'])
    assert.notEqual(sha256[k],evidence.nativePanelTiming.sha256[k]);
  assert.equal(motion.referenceTracesSha256,evidence.nativePanelTiming.motion.referenceTracesSha256);
  for (const model of Object.values(motion.models)) {
    const {byFrame,cadence}=model.dragRepeat;
    assert.equal(byFrame.through99,55);
    assert(byFrame.peakDegrees99>=0 && byFrame.peakDegrees99<=.00002);
    assert.equal(cadence.skippedTotal+cadence.deferredTotal,0);
  }
  assert.deepEqual(Object.keys(powerCaptures),['body','idle','ev','mixed','regen','charge','ice']);
  assert.equal(new Set(Object.values(powerCaptures)).size,7);
  for (const digest of Object.values(powerCaptures)) assert.match(digest,/^[a-f0-9]{64}$/);
}
verifyPowerAndControls(evidence.nativePowerAndControls);
function verifyLayoutAndEnergy(record) {
  verifyPowerAndControls(record,['rimmotion','rimmotion']);
  for (const k of ['app','test','nativeHome'])
    assert.notEqual(record.sha256[k],evidence.nativePowerAndControls.sha256[k]);
  const {kmh,minimumPercent,attempts}=record.validation.rimContrast;
  assert.deepEqual(kmh,[0,6,8,10,20,30,0]);
  assert.equal(minimumPercent,70);
  assert.deepEqual(attempts.map(a=>a.date),record.validation.batches.slice(3).map(b=>b.date));
  assert.deepEqual(attempts.map(a=>a.passed),[false,true,true]);
  for (const {passed,rows} of attempts) {
    assert.deepEqual(rows.map(r=>r.side),passed ? ['side','side','sideLeft','sideLeft'] : ['sideLeft']);
    for (const {samples,percent} of rows) {
      assert.equal(samples.length,kmh.length);
      assert(samples.every(v=>Number.isFinite(v) && v>0));
      assert.equal(percent,+(100*samples[2]/samples[0]).toFixed(3));
      assert.equal(samples[2] > samples[0]*minimumPercent/100,passed);
      assert(samples[0]>15 && samples[1]>.7*samples[0] && samples[4]<.8*samples[3]
        && samples[5]<.92*samples[4] && samples[6]>1.45*samples[5]);
    }
  }
}
verifyLayoutAndEnergy(evidence.nativeLayoutAndEnergy);
for (const spoil of [v=>v.failedBeforeRetry.pop(),v=>v.rimContrast.attempts.shift(),
  v=>v.rimContrast.minimumPercent--, v=>v.rimContrast.attempts[0].rows[0].percent++]) {
  const invalid=structuredClone(evidence.nativeLayoutAndEnergy);
  spoil(invalid.validation);
  assert.throws(()=>verifyLayoutAndEnergy(invalid),assert.AssertionError);
}
for (const spoil of [
  d=>d.validation.powerCaptures.mixed=d.validation.powerCaptures.ev,
  d=>d.validation.modes.pop(), d=>d.sha256.test=evidence.nativePanelTiming.sha256.test,
  d=>d.nativeHomeResume.ssim.live=0, d=>d.validation.batches[2].requested++,
  d=>d.motion.referenceTracesSha256=d.sha256.app,
  d=>d.motion.models.phev19.dragRepeat.byFrame.peakDegrees99=.02,
  d=>d.motion.models.gt.dragRepeat.cadence.deferredTotal=1
]) {
  const invalid=structuredClone(evidence.nativePowerAndControls);
  spoil(invalid);
  assert.throws(()=>verifyPowerAndControls(invalid),assert.AssertionError);
}
verifyPanelTiming(evidence.nativePanelTiming,[1,12,1,49]);
for (const spoil of [d=>d.motion.models.hev.drag.cadence.through99++,
  d=>d.validation.modes[0]='omitted',d=>d.validation.batches[3].requested--,
  d=>d.validation.batches[2].date=d.validation.batches[0].date,
  d=>d.nativeHomeResume.rgbSha256.foto=d.nativeHomeResume.rgbSha256['start-angle'],
  d=>d.nativeHomeResume.sha256=d.sha256.app,
  d=>d.motion.models.gt.dragRepeat.cadence.submitMs.p50=0,
  d=>d.panels[1].responseMs++,d=>d.sha256.nativeHome=d.sha256.app]) {
  const invalid=structuredClone(evidence.nativePanelTiming);
  spoil(invalid);
  assert.throws(()=>verifyPanelTiming(invalid,[1,12,1,49]),assert.AssertionError);
}
for (const spoil of [d=>d.controls.ghost[0].returned--,d=>d.motion.ghost[1].paintRestored--,
  d=>d.motion.camera.models.gt.dragRepeat.byFrame.peakDegrees99=1,
  d=>d.motion.camera.models.hev.drag.gaps.native.medianMs=0,
  d=>d.controls.sha256.app=d.motion.sha256.app,d=>d.summary.liveMs++]) {
  const invalid=structuredClone(evidence.nativeGestureParity);
  spoil(invalid);
  assert.throws(()=>verifyGestureRuns(invalid),assert.AssertionError);
}
for (const spoil of [d=>d.cancellation.stages.pop(),d=>d.gt.rear[2]=0,d=>d.gt.outsideAlpha++,
  d=>d.fit[2].counts[1]=5,d=>d.bodyComparison.total.visiblePixels++,d=>d.summary.nativeModelMs++]) {
  const invalid=structuredClone(evidence.nativeGtWheels);
  spoil(invalid);
  assert.throws(()=>verifyGtSwitch(invalid),assert.AssertionError);
}
for (const spoil of [d=>d.frames.body.beforeAfter.differentPixels++,d=>d.bodies.gt.changed.push('indices'),
  d=>d.trials[0].boot.matchedMs=0,d=>d.summary.base.fps++,d=>d.validation[1].passed.pop()]) {
  const invalid=structuredClone(bodyComparison);
  spoil(invalid);
  assert.throws(()=>verifyBodyComparison(invalid),assert.AssertionError);
}
checkCadenceArchive(tyrePreview);
for (const {web,native} of tyrePreview.rounds) verifyPair(web,native,true,true);
verifyTyrePreview(tyrePreview);
for (const spoil of [
  d=>{ d.tyreFit.installed[0].steps[1].leftWheelPixels=0; },
  d=>{ d.tyreFit.isolated[1].changeOnReturn.rightWheelPixels=1000; },
  d=>{ d.tyreFit.installed[1].normalResize[0].outsidePixels=25; },
  d=>{ d.tyreFit.installed[0].counts[0]--; },
  d=>{ d.tyreFit.bodies.hev.unchangedMeshes--; },
  d=>{ d.tyreFit.bodies.gt.innerTriangles=0; },
  d=>{ d.experiment.rings.summary.rings.doneMs--; },
  d=>{ d.experiment.morph.trials[0].version='morph'; },
  d=>{ d.experiment.rejected.control.change19To22.leftWheelPixels=50; },
]) {
  const invalid = structuredClone(tyrePreview);
  spoil(invalid);
  assert.throws(()=>verifyTyrePreview(invalid),assert.AssertionError);
}

assert.notEqual(orbitRun.pacing.appSha256, orbitRun.sha256.app);
assert.equal(orbitRun.pacing.rows.length, 8);
assert.equal(orbitRun.pacing.rows.filter(x=>x.enabled).length, 4);
for (const row of orbitRun.pacing.rows) {
  assert.equal(row.yields, row.enabled ? row.signals : 0);
  assert(row.presentation.frames > 0 && row.presentation.fps > 0);
}
for (const spoil of [
  data => { data.orbit.models.hev.drag.current.through99--; },
  data => { data.orbit.models.gt.tilt.current.peakDegrees99 = -1; },
  data => { data.initialization.runs[0].steps.pop(); },
  data => { data.diagrams.motion[0].last = data.diagrams.motion[0].first; },
  data => { data.diagrams.hashes['hev-1'] = data.diagrams.hashes['hev-2']; },
]) {
  const invalid = structuredClone(orbitRun);
  spoil(invalid);
  assert.throws(()=>verifyOrbitRun(invalid), assert.AssertionError);
}
for (const spoil of [
  x=>{x.rows[0].windowMs.swap.p99 = -1;},
  x=>{delete x.rows[1].windowMs.input;},
  x=>{x.rows[2].windowMs.samples = 0;},
  x=>{x.rows[3].missed++;},
  x=>{x.images['gt-low.png'].count = -1;},
  x=>{x.clip.app = x.control.app;},
]) {
  const bad = structuredClone(latest.xrayExperiment);
  spoil(bad);
  assert.throws(()=>checkScissorExperiment(bad),assert.AssertionError);
}
function checkLateGrant({settingsOnly,partialWithTripMarker,backupOnly,settingsIntact}) {
  assert(settingsIntact);
  for (const restore of [settingsOnly,partialWithTripMarker]) {
    assert(restore.sameProcess && restore.dashboardMs > 0);
    assert(restore.dashboardMs <= restore.firstFrameMs && restore.modelReadyMs > 0);
  }
  assert.equal(backupOnly.sameProcess,false);
  assert(backupOnly.trips > 0 && backupOnly.km > 0 && backupOnly.dailyKm === backupOnly.km);
  assert.equal(backupOnly.integrity,'ok');
}
checkLateGrant(current.storageRestore);
for (const spoil of [
  data => { data.settingsOnly.sameProcess = false; },
  data => { data.partialWithTripMarker.firstFrameMs = 0; },
  data => { data.backupOnly.dailyKm = 0; },
  data => { data.settingsIntact = false; },
]) {
  const invalid = structuredClone(current.storageRestore);
  spoil(invalid);
  assert.throws(()=>checkLateGrant(invalid),assert.AssertionError);
}
for (const spoil of [
  data => { data.resume.captureEndMs = data.resume.modelDisplayedMs; },
  data => { data.resume.rgbSha256.foto = data.resume.rgbSha256['ao-vivo']; },
  data => { data.motionPath[3].pinchFrames = 0; },
  data => { data.rounds[0].native.samples[2].presentation.syncStartNs += 500000; },
  data => { data.coverage.validation.pop(); },
]) {
  const invalid = structuredClone(archive);
  spoil(invalid);
  assert.throws(()=>checkCadenceArchive(invalid),assert.AssertionError);
}
const pair = evidence.sevenScenarioComparison.rounds[0];
const web = {complete:true, ...pair.web};
const native = {
  complete:true, sdk:evidence.sdk, seconds:evidence.windowSeconds,
  pkg:'com.havalh6.viewer.nativepreview', boots:[pair.native.boot], samples:pair.native.samples,
};
verifyPair(web,native);
assert.throws(()=>verifyPair(web,native,true));
const withLayers = structuredClone([web,native]);
for (const side of withLayers) for (const sample of side.samples.slice(1,4)) {
  sample.presentation = {...scheduled};
}
verifyPair(...withLayers,true);
const [layerWeb,layerNative] = withLayers;
const clockRow = summarizePairs([{web:layerWeb,native:{boot:layerNative.boots[0],samples:layerNative.samples}}])
  .windows.find(s=>s.name==='drive' && s.build==='native');
assert.deepEqual([clockRow.syncStartHz,clockRow.syncEndHz,clockRow.presentedFps],[50,40,2]);
for (const bad of [{fps:100}, {longestMs:0}, {duplicates:127}, {periodNs:Infinity},
    {syncStartNs:null}, {syncEndNs:-2}, {syncStartNs:2.5}]) {
  const invalidPair = structuredClone(withLayers);
  Object.assign(invalidPair[1].samples[2].presentation, bad);
  assert.throws(()=>verifyPair(...invalidPair,true), assert.AssertionError);
}
const rounds = evidence.sevenScenarioComparison.rounds;
const summary = summarizePairs(rounds);
assert.equal(summary.modelSpeedup,11.86);
assert.equal(summary.photoMs,160);
assert.equal(summary.liveMs,1165);
assert.deepEqual(summary.windows.find(s=>s.name==='drive' && s.build==='native'),{
  name:'drive',build:'native',fps:58.69,cpu:46.15,pssMiB:118.63,jank:0,ui:1766,missed:0,
});
assert.equal(summarizePairs(rounds.slice(0,2)).nativeModelMs,287.5);
const invalid = [
  (w,n) => { n.samples.pop(); },
  (w,n) => { n.samples[2].fps = 0; },
  (w,n) => { n.samples[0].pssMiB = null; },
  (w,n) => { n.boots[0].previewDrawMs = n.boots[0].doneMs+1; },
  (w,n) => { n.pkg = 'com.havalh6.viewer'; },
  w => { w.samples[5].errors.push('range'); },
  w => { w.samples[2].dpr = 0.5; },
  w => { w.samples[6].responseMs = []; },
  w => { w.boot.welcome = true; },
  w => { w.samples[1].orbit = false; },
  w => { w.samples[2].speed = 0; },
  w => { w.samples[3].xray = false; },
  w => { w.samples[4].card = null; },
  (w,n) => { n.samples[5].responseMs[4] = null; },
  (w,n) => { n.samples[1].elapsedMs *= 2; },
  (w,n) => { delete n.boots[0].previewMs; },
];
for (const spoil of invalid) {
  const [reference,preview] = structuredClone([web,native]);
  spoil(reference,preview);
  assert.throws(()=>verifyPair(reference,preview),assert.AssertionError);
}
console.log('Android 9 comparisons, resume and idle checks passed. Rejected',invalid.length,'invalid measurements.');
