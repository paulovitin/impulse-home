// Reproducible API-28 comparison. Only controls the emulator's disposable native preview.
import { execFileSync, spawn } from 'node:child_process';
import { writeFileSync } from 'node:fs';
import { createInterface } from 'node:readline';
import { parseArgs } from 'node:util';
import { setTimeout as sleep } from 'node:timers/promises';
import { animated, fullPowerPresentation, fullPresentation, panelPresentations, presentationStats, verifyWindowStats } from './android9-presentation.mjs';

const {values} = parseArgs({options: {
  serial: { type: 'string', default: process.env.ANDROID_SERIAL || '' },
  runs: { type: 'string', default: '3' },
  sec: { type: 'string', default: '10' },
  output: { type: 'string', default: 'native-perf.json' },
  smoke: { type: 'boolean', default: false },
  scenario: { type: 'string' },
  resume: { type: 'boolean', default: false },
  'skip-boot': { type: 'boolean', default: false },
  'only-boot': { type: 'boolean', default: false },
  presentation: { type: 'boolean', default: false },
  'panel-offset': { type: 'string' },
  'full-presentation': { type: 'boolean', default: false },
  'steady-flow': { type: 'boolean', default: false },
  'window-stats': { type: 'boolean', default: false },
}});
const runs = Number(values.runs);
const seconds = Number(values.sec);
if (!Number.isInteger(runs) || runs < 1 || runs > 10 || !Number.isInteger(seconds) || seconds < 3 || seconds > 60)
  throw new Error('Use 1–10 repetitions and 3–60 seconds per window.');
const target = values.serial ? ['-s',values.serial] : [];
const pkg = 'com.havalh6.viewer.nativepreview';
const runner = pkg+'.test/com.havalh6.viewer.NativeBenchmark';
const supported = ['idle','orbit','drive','xray','power','panels','pages'];
if (values.scenario !== undefined && (![...supported,'motion'].includes(values.scenario) || values.smoke || values['only-boot']))
  throw new Error('Choose one --scenario from '+supported.join(', ')+', motion without --smoke or --only-boot.');
const scenarios = values.scenario==='motion' ? animated : values.scenario ? [values.scenario] : supported;
const panelOffset = values['panel-offset'];
const steadyFlow = values['steady-flow'];
const fullWindow = values['full-presentation'];
if (fullWindow && !(values.presentation && seconds===10 && (steadyFlow || scenarios.some(s=>animated.includes(s)))))
  throw new Error('Use --full-presentation with --presentation --sec 10 and a suite containing motion or --steady-flow.');
if (steadyFlow && values.scenario !== 'power')
  throw new Error('Use --steady-flow with --scenario power.');
if (panelOffset!==undefined && (values.scenario!=='panels' || seconds!==10 || !/^[0-4]$/.test(panelOffset)))
  throw new Error('Use --panel-offset 0–4 with --scenario panels --sec 10.');
const adb = (...args) => execFileSync('adb',[...target,...args],{encoding:'utf8',timeout:15000}).trim();
const shell = (...args) => adb('shell',...args);
if (shell('getprop','ro.kernel.qemu') !== '1') throw new Error('Select an Android emulator with --serial.');
if ((values.smoke || !values['only-boot']) && !shell('pm','list','instrumentation').includes(runner))
  throw new Error('Install the debug and androidTest APKs built with -PnativePreview.');
const report = {
  date: new Date().toISOString(), sdk: shell('getprop','ro.build.version.sdk'),
  display: shell('wm','size'), density: shell('wm','density'),
  pkg, runs, seconds, boots: [], samples: [],
};
function save() { writeFileSync(values.output,JSON.stringify(report,null,2)+'\n'); }

async function instrument(modes) {
  const child = spawn('adb',[...target,'shell','am','instrument','-w','-r','-e','runs',String(runs),
    '-e','ms',String(seconds*1000),'-e','scenarios',modes,
    '-e','presentation',String(values.presentation),'-e','panelOffset',panelOffset ?? '0',
    '-e','steadyFlow',String(steadyFlow),'-e','fullPresentation',String(fullWindow),
    '-e','windowStats',String(values['window-stats']),runner],{stdio:['ignore','pipe','inherit']});
  const result = new Promise((resolve,reject) => {
    child.on('error',reject);
    child.on('close',code => code === 0 ? resolve() : reject(new Error('adb returned '+code)));
  });
  const watchdog = setTimeout(()=>child.kill(),(120 + runs*scenarios.length*(seconds+12))*1000);
  let ok = false;
  try {
    for await (const line of createInterface({input:child.stdout})) {
      const prefix = 'INSTRUMENTATION_STATUS: sample=';
      if (line.startsWith(prefix)) {
        const row = JSON.parse(line.slice(prefix.length));
        if (values['window-stats']) verifyWindowStats(row);
        if (values.presentation && row.name==='panels' && seconds===10) {
          const {clock,result} = panelPresentations(row);
          row.panelClock = clock;
          row.panelTrace.forEach((step,i)=>{ step.presentation=result[i]; });
          delete row.panelLayers;
          delete row.syncStart;
          delete row.syncEnd;
        }
        if (steadyFlow !== !!row.steadyFlow) throw new Error('Unexpected power flow fixture');
        if (values.presentation && (steadyFlow || animated.includes(row.name))) {
          try {
            row.presentation = presentationStats(row.layerHistory, row.presentationEnd, row.syncStart, row.syncEnd, steadyFlow ? 2 : 1);
          } catch (error) {
            console.error('Rejected presentation sample', row.rep, row.name, row.measuredLayer ?? 'legacy layer');
            throw error;
          }
          delete row.syncStart;
          delete row.syncEnd;
          if (fullWindow) {
            row.fullPresentation = steadyFlow ? fullPowerPresentation(row)
              : fullPresentation(row.motionHistory,row.motionStart,row.motionEnd,1);
            delete row.motionHistory;
            delete row.motionStart;
            delete row.motionEnd;
            delete row.powerHistory;
            delete row.powerStart;
            delete row.powerEnd;
          }
          delete row.layerHistory;
          delete row.presentationEnd;
        }
        const expected = scenarios[report.samples.length % scenarios.length];
        if (row.name !== expected || row.rep !== Math.floor(report.samples.length / scenarios.length)+1)
          throw new Error('Unexpected measurement order');
        if (row.elapsedMs < seconds*990 || !Number.isFinite(row.cpu) || !(row.pssMiB > 0))
          throw new Error('Invalid measurement '+line);
        report.samples.push(row);
        save();
        console.log(row.rep,row.name,row.fullPresentation ? row.fullPresentation.fps+' FPS full'
          : steadyFlow && row.presentation ? row.presentation.fps+' FPS tail'
          : row.fps.toFixed(2)+' FPS',row.cpu.toFixed(1)+'% CPU',
            row.pssMiB.toFixed(1)+' MiB',row.jank+'/'+row.ui+' janky',row.missed+' missed');
      } else if (line.includes('result=PASS')) ok = true;
      else if (!line.startsWith('INSTRUMENTATION_STATUS_CODE')) console.log(line);
    }
    await result;
    if (!ok) throw new Error('Instrumentation failed. See the emulator crash buffer.');
  } finally { clearTimeout(watchdog); }
}

async function coldBoot(rep) {
  if (values.resume) {
    if (!shell('dumpsys','window','windows').split('\n').some(s=>s.includes('mCurrentFocus') && s.includes(pkg)))
      throw new Error('Open the preview with the car visible before a --resume measurement.');
    shell('input','keyevent','KEYCODE_HOME');
    await sleep(1400);
  }
  shell('am','force-stop',pkg);
  const log = spawn('adb',[...target,'logcat','-T','1','-v','epoch','ActivityManager:I','H6Native:I','*:S'],
                    {stdio:['ignore','pipe','inherit']});
  const times = {};
  const lines = createInterface({input:log.stdout});
  const start = 'cmp='+pkg+'/com.havalh6.viewer.MainActivity';
  lines.on('line',line => {
    const at = Number(line.trim().split(/\s+/)[0])*1000;
    if (line.includes('START u0') && line.includes(start)) times.start = at;
    if (!times.start || !line.includes('H6Native')) return;
    if (line.includes('Model phev34 ready')) times.model = at;
    if (line.includes('First model frame')) times.frame = at;
    if (line.includes('Restore frame submitted')) times.submitted = at;
    const transfer = line.match(/Restore transfer us (-?\d+) (-?\d+) (\d+)/);
    if (transfer && !times.matched) {
      times.matched = at;
      times.transfer = transfer.slice(1).map(Number);
    }
    if (line.includes('Dashboard first draw')) times.dashboard = at;
    if (line.includes('Preview mounted')) times.preview = at;
    if (line.includes('Preview first draw')) times.previewDraw = at;
    if (line.includes('Restored model displayed')) times.done = times.restored = at;
    if (line.includes('Intro finished') && !times.preview) times.done = at;
  });
  try {
    await sleep(450);
    const output = shell('am','start','-W','-n',pkg+'/com.havalh6.viewer.MainActivity');
    const activityMs = Number(output.match(/ThisTime:\s*(\d+)/)?.[1]);
    for (let i=0;i<340 && !times.done;i++) await sleep(100);
    if (!Number.isFinite(activityMs) || !times.done || !times.dashboard || !times.model || !times.frame)
      throw new Error('Could not observe a complete PHEV launch '+JSON.stringify(times));
    const row = {rep,activityMs};
    for (const key of ['model','frame','dashboard','done']) row[key+'Ms'] = Math.round(times[key]-times.start);
    if (times.preview) row.previewMs = Math.round(times.preview-times.start);
    if (times.previewDraw) row.previewDrawMs = Math.round(times.previewDraw-times.start);
    if ((values.resume || times.preview) && (!times.preview || !times.previewDraw || !times.restored ||
        times.previewDraw < times.preview || times.previewDraw > times.restored))
      throw new Error('The app did not display the previous frame before switching to live 3D');
    if (row.dashboardMs<0 || row.doneMs<row.dashboardMs || row.previewMs>row.doneMs)
      throw new Error('Unexpected dashboard timing');
    if (times.restored && times.submitted) row.submittedMs = Math.round(times.submitted-times.start);
    if (times.restored && times.transfer) {
      row.matchedMs = Math.round(times.matched-times.start);
      [row.firstUpdateFromBufferUs,row.lastUpdateFromBufferUs,row.matchFromBufferUs] = times.transfer;
    }
    report.boots.push(row);
    save();
    console.log('boot',JSON.stringify(row));
  } finally {
    lines.close();
    log.kill();
  }
}

if (values.smoke) {
  await instrument('smoke');
  console.log('Smoke test passed.');
} else {
  if (!values['skip-boot']) for (let rep=1;rep<=runs;rep++) await coldBoot(rep);
  if (!values['only-boot']) {
    await instrument(scenarios.join(','));
    if (report.samples.length !== runs * scenarios.length) throw new Error('Missing samples.');
  }
  report.complete = true;
  save();
  console.log('Saved '+values.output);
}
