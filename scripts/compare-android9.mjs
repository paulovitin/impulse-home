// Compare two local, side-by-side builds. See docs/engineering/performance-android-9.md.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as sleep } from 'node:timers/promises';
import { parseArgs } from 'node:util';
import { adb, attach } from './device-cdp.mjs';
import { activityLayer, animated, fullPresentation, motionHistory, presentationStats, verifyWindowStats } from './android9-presentation.mjs';

const web = 'com.havalh6.viewer.webcomparison';
const preview = 'com.havalh6.viewer.nativepreview';
const activity = web + '/com.havalh6.viewer.MainActivity';
const scenarios = ['idle','orbit','drive','xray','power','panels','pages'];
const panelCards = ['climate','consumption','driving','range','power'];
const shell = command => adb(['shell', command], {timeout: 45000});
const save = (file, value) => writeFileSync(file, JSON.stringify(value,null,2)+'\n');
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
function cpuSnapshot(app, renderer) {
  const [all, ...processes] = shell(`head -1 /proc/stat; cat /proc/${app}/stat /proc/${renderer}/stat`).split('\n');
  assert.equal(processes.length,2);
  const total = all.split(/\s+/).slice(1,9).reduce((sum,value)=>sum+Number(value),0);
  let used = 0;
  for (const proc of processes) {
    const fields = proc.slice(proc.lastIndexOf(')')+2).split(/\s+/);
    used += Number(fields[11])+Number(fields[12]);
  }
  return {total,used};
}

function pss(pid) {
  return Number(shell('dumpsys meminfo '+pid).match(/TOTAL:\s+(\d+)/)[1])/1024;
}

async function webBoot(cdp, start) {
  return cdp.evaluate(`new Promise(resolve => {
    const metrics = {}, offset = performance.timeOrigin - ${start};
    function mark(key) {
      if (!(key in metrics)) metrics[key] = Math.round(performance.now() + offset);
    }
    function tick() {
      const app = window.__app;
      if (app && app.model) mark('modelMs');
      if (app && app._perf && app._perf.mainTris > 10000) mark('frameMs');
      if (app && app._introPlayed && !app._introActive && !app._intro && app.model && metrics.frameMs) {
        mark('doneMs');
        resolve({...metrics,trim:app.state.modelTrim,focus:app._desktopIndex,
          welcome:app.state.firstRunSetupOpen,visible:!document.hidden});
        return;
      }
      requestAnimationFrame(tick);
    }
    tick();
    setTimeout(()=>resolve({...metrics, timeout:true}),33000);
  })`);
}

async function webWindow(cdp, renderer, name, presentation, full) {
  await cdp.evaluate(`(function(app) {
    const mode = '${name}';
    clearInterval(window.tempSpeed);
    if (app.state.focusedCardType) app._closeFocusedCard();
    if (app._desktopIndex!==1) app._switchDesktop(1);
    if (app.state.powertrainOn!==(mode==='xray')) app._togglePowertrainFromFab();
    app._setCamOption('camOrbitEnabled',mode==='orbit'||mode==='xray');
    app._applyCarSpeed(0);
    if (mode==='drive') {
      let i=0;
      const change=()=>{
        app._applyCarSpeed(60+5*Math.sin(++i/10));
        app._applyCarSteering(8*Math.sin(i/7));
      };
      change();
      window.tempSpeed=setInterval(change,50);
    } else app._applyCarSteering(0);
    if (mode==='power') app._openFocusedCard('power');
    app.requestRender(5);
    return true;
  })(__app)`);
  await sleep(name==='xray' ? 4800 : 3200);
  assert(shell('dumpsys window | grep mCurrentFocus').includes(web));
  const measureLayer = presentation && animated.includes(name);
  const layer = measureLayer && full ? activityLayer(shell('dumpsys SurfaceFlinger --list'), activity) : null;
  const syncStart = measureLayer && shell('dumpsys SurfaceFlinger --dispsync');
  shell('dumpsys gfxinfo '+web+' reset >/dev/null');
  const before = cpuSnapshot(cdp.pid,renderer);
  const startNs = layer && Math.round(parseFloat(shell('cat /proc/uptime'))*1e9);
  const readLayer = () => shell('dumpsys SurfaceFlinger --latency '+layer);
  const [history, data] = await Promise.all([layer && motionHistory(readLayer), cdp.evaluate(`(async function(app) {
    const responseMs=[], errors=[], panelTrace=[];
    const cards = ${JSON.stringify(panelCards)};
    const change=(value,page,i)=>setTimeout(()=>{
      const t=performance.now();
      if (page) app._switchDesktop(value);
      else if (value) app._openFocusedCard(value);
      else app._closeFocusedCard();
      const dispatch=performance.now()-t;
      requestAnimationFrame(()=>{
        const first=performance.now()-t;
        requestAnimationFrame(()=>{
          const second=+(performance.now()-t).toFixed(1);
          responseMs.push(second);
          if (!page) panelTrace[i]={card:cards[i>>1],open:value!==null,
            dispatchMs:+dispatch.toFixed(1),firstMs:+first.toFixed(1),secondMs:second};
        });
      });
      setTimeout(()=>{
        if (page ? app._desktopIndex!==value : app._desktopIndex!==1 ||
            (app.state.focusedCardType||null)!==value) errors.push(i);
      },350);
    },page?300+2400*i:150+970*i);
    if ('${name}'==='panels') cards.flatMap(card=>[card,null])
      .forEach((value,i)=>change(value,false,i));
    if ('${name}'==='pages') [2,1,0,1].forEach((value,i)=>change(value,true,i));
    const d=await __diag(10000);
    return {fps:d.realFps,window:d.windowSec,submitMs:d.submitMsP50,triangles:d.triangles,
      dpr:d.dpr,visible:d.visibility==='visible'&&d.rafAlive,errors,responseMs,
      ...(panelTrace.length ? {panelTrace} : {}),
      card:app.state.focusedCardType,desktop:app._desktopIndex,xray:app.state.powertrainOn,
      model:!!app.model,orbit:!!app.state.camOrbitEnabled,speed:app._currentMotionSpeed()};
  })(__app)`)]);
  const after = cpuSnapshot(cdp.pid,renderer);
  if (measureLayer) {
    const [uptime, ...tail] = shell('cat /proc/uptime; dumpsys SurfaceFlinger --latency '+(layer || activity+'#0')).split('\n');
    const endNs = Math.round(parseFloat(uptime)*1e9);
    data.presentation = presentationStats(tail.join('\n'), endNs,
      syncStart, shell('dumpsys SurfaceFlinger --dispsync'));
    if (layer) {
      await sleep(100);
      history.push(readLayer());
      data.measuredLayer = layer;
      data.fullPresentation = fullPresentation(history,startNs,endNs,1);
    }
  }
  const gfx = shell('dumpsys gfxinfo '+web);
  validateReference({name,...data});
  const result = {name,...data,cpu:400*(after.used-before.used)/(after.total-before.total),
    pssMiB:pss(cdp.pid)+pss(renderer),ui:Number(gfx.match(/Total frames rendered: (\d+)/)[1]),
    jank:Number(gfx.match(/Janky frames: (\d+)/)[1]),missed:Number(gfx.match(/Number Frame deadline missed: (\d+)/)[1])};
  validateWindow(result);
  return result;
}

async function referenceRun(run, output, presentation, full) {
  shell('am force-stop '+web);
  await sleep(1000);
  const start = Number(shell('date +%s%3N; am start -W -n '+activity).split('\n')[0]);
  assert(Number.isSafeInteger(start));
  let cdp;
  try {
    cdp = await attach(web,activity);
    const boot = await webBoot(cdp,start);
    assert(boot.doneMs && boot.trim==='phev34' && !boot.welcome && boot.focus===1 && boot.visible,JSON.stringify(boot));
    const renderer = Number(shell('pidof com.google.android.webview:sandboxed_process0'));
    assert(Number.isInteger(renderer) && renderer>0, 'Expected one WebView renderer');
    const result = {run,boot,samples:[]};
    save(output,result);
    await cdp.evaluate('__app._maybeAdaptDPR=()=>{};true');
    for (const name of scenarios) {
      const sample = await webWindow(cdp,renderer,name,presentation,full);
      console.log(run,'web',name,sample.fps,'FPS',sample.cpu.toFixed(1)+'% CPU',sample.pssMiB.toFixed(1)+' MiB');
      result.samples.push(sample);
      save(output,result);
    }
    result.complete = true;
    save(output,result);
  } finally {
    if (cdp) {
      cdp.close();
      adb(['forward','--remove','tcp:'+cdp.port]);
    }
    shell('am force-stop '+web);
  }
}

async function main() {
  const {values} = parseArgs({options:{
    serial:{type:'string',default:process.env.ANDROID_SERIAL},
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
  if (!values.verify) {
    if (values.serial) process.env.ANDROID_SERIAL = values.serial;
    assert.equal(shell('getprop ro.kernel.qemu'),'1','Select an emulator with --serial');
    assert.equal(shell('getprop ro.build.version.sdk'),'28');
    assert.equal(shell('cat /proc/stat | grep -c "^cpu[0-9]"'),'4');
    assert.equal(shell('wm size'),'Physical size: 1920x720');
    assert.equal(shell('wm density'),'Physical density: 160');
    assert(shell('pm path '+web).startsWith('package:'),'Install the reference build');
    assert(shell('pm list instrumentation').includes(preview+'.test/com.havalh6.viewer.NativeBenchmark'));
    assert(shell('dumpsys window | grep mCurrentFocus').includes(preview),'Open the native preview with the vehicle visible');
    mkdirSync(dir,{recursive:true});
    for (let i=1;i<=runs;i++) {
      for (const prefix of ['web','native']) {
        const name = join(dir,prefix+i+'.json');
        assert(!existsSync(name), 'Choose a fresh output directory, found '+name);
      }
    }
    shell('input keyevent KEYCODE_HOME');
    await sleep(1500);
    shell('am force-stop '+preview);
  }
  const pairs = [];
  for (let i=1;i<=runs;i++) {
    const webFile = join(dir,'web'+i+'.json');
    const nativeFile = join(dir,'native'+i+'.json');
    if (!values.verify) {
      await referenceRun(i,webFile,values.presentation,full);
      await sleep(2000);
      execFileSync(process.execPath,[fileURLToPath(new URL('./native-perf.mjs',import.meta.url)),
        '--runs','1','--output',nativeFile,...(values.presentation ? ['--presentation'] : []),
        ...(full ? ['--full-presentation'] : []),
        ...(values['window-stats'] ? ['--window-stats'] : [])],{stdio:'inherit'});
      await sleep(2000);
    }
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
