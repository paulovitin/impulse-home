// Run the independent Android functional checks against one installed preview.
// Each instrumentation invocation starts its own process and shares saved prefs.
import { execFileSync } from 'node:child_process';
import { writeFileSync } from 'node:fs';
import { parseArgs } from 'node:util';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

export const checks = {
  media: ['mediasession', 'projectionmedia', 'mediawidget', 'mediarail', 'defaultapps'],
  desktop: ['desktopswipe', 'transitions', 'popupframes', 'desktopcamera', 'driving',
    'navigation', 'wallpaper', 'editorgallery', 'pagination', 'widgets', 'appearance', 'permissions'],
  energy: ['tripdemo', 'energy', 'energypopup', 'trips', 'player', 'map', 'graphs', 'range', 'rangewidget',
    'powerwidgets', 'powerart', 'power3d', 'powerpacks', 'ghostfallback'],
  vehicle: ['commands', 'status', 'statusconsole', 'statusdemo', 'statuswidget', 'openings',
    'openingtiming', 'openingmotion', 'gthatch', 'climate', 'hotspots', 'engine'],
  scene: ['textures', 'settings', 'thumbnails', 'damping', 'motionpath', 'orbitcamera', 'eventorbit',
    'rimmotion', 'cadence', 'wind', 'vignette', 'fog', 'lamps', 'lighting', 'streak', 'streaktrims',
    'hdr', 'catalog', 'trimswap', 'tyres', 'bodyframes', 'gtwheels'],
  integration: ['smoke'],
};
export function passed(log) {
  return /^INSTRUMENTATION_RESULT: result=PASS\r?$/m.test(log)
    && /^INSTRUMENTATION_CODE: -1\r?$/m.test(log)
    && !/^INSTRUMENTATION_(?:FAILED|ABORTED|RESULT: (?:error|shortMsg)=)/m.test(log);
}

export function focusedWindow(log) {
  return log.match(/^INSTRUMENTATION_RESULT: focus=(ImmersiveModeConfirmation|unknown|none|[\w.]+\/[\w.$]+)\r?$/m)?.[1]
    ?? 'unavailable';
}

const pkg = 'com.havalh6.viewer.nativepreview';
const runner = pkg + '.test/com.havalh6.viewer.NativeBenchmark';

function main() {
  const {values} = parseArgs({options: {
    serial: {type: 'string', default: process.env.ANDROID_SERIAL || ''},
    output: {type: 'string', default: 'native-checks.json'},
    only: {type: 'string'},
    snapshots: {type: 'boolean', default: false},
    presentation: {type: 'boolean', default: false},
  }});
  const all = Object.values(checks).flat();
  const selected = values.only === undefined ? all : values.only.split(',');
  if (new Set(selected).size !== selected.length || selected.some(mode => !all.includes(mode)))
    throw new Error('Choose unique modes from ' + all.join(', '));
  if (values.presentation && (!values.snapshots || !selected.includes('motionpath')))
    throw new Error('--presentation requires motionpath with --snapshots.');
  const target = values.serial ? ['-s', values.serial] : [];
  const shell = (...args) => execFileSync('adb', [...target, 'shell', ...args],
    {encoding: 'utf8', timeout: args[0] === 'am' ? 240000 : 15000}).trim();
  if (shell('getprop', 'ro.kernel.qemu') !== '1') throw new Error('Select an emulator with --serial.');
  if (values.presentation && shell('getprop', 'ro.build.version.sdk') !== '28')
    throw new Error('Gesture presentation timing requires the Android 9 emulator.');
  if (!shell('pm', 'list', 'instrumentation').includes(runner))
    throw new Error('Install both native preview APKs first.');
  function digest(name) {
    const apk = shell('pm', 'path', name).match(/^package:(\/[\w/+.=-]+\.apk)$/m)?.[1];
    if (!apk) throw new Error('Missing APK for ' + name);
    const sha = shell('sha256sum', apk).split(/\s+/)[0];
    if (!/^[\da-f]{64}$/.test(sha)) throw new Error('Cannot hash ' + name);
    return sha;
  }
  const report = {
    date: new Date().toISOString(), sdk: shell('getprop', 'ro.build.version.sdk'),
    display: shell('wm', 'size'), density: shell('wm', 'density'),
    sha256: {app: digest(pkg), test: digest(pkg + '.test')},
    requested: selected.length, snapshots: values.snapshots, presentation: values.presentation, complete: false, results: [],
  };
  function save() { writeFileSync(values.output, JSON.stringify(report, null, 2) + '\n'); }
  save();
  for (const [group, modes] of Object.entries(checks)) {
    for (const mode of modes) {
      if (!selected.includes(mode)) continue;
      const result = {group, mode, passed: false};
      try {
        const log = shell('am', 'instrument', '-w', '-r', '-e', 'runs', '1',
          '-e', 'presentation', String(values.presentation && mode === 'motionpath'),
          '-e', 'snapshots', String(values.snapshots), '-e', 'scenarios', mode, runner);
        result.passed = passed(log);
        if (result.passed) {
          const status = log.split(/\r?\n/).filter(line => line.startsWith('INSTRUMENTATION_STATUS: '));
          if (status.length) result.status = status.map(line => line.slice('INSTRUMENTATION_STATUS: '.length));
        } else {
          result.focus = focusedWindow(log);
          // Retain the assertion and root cause even for long minified stack traces.
          const failure = log.search(/^INSTRUMENTATION_(?:FAILED|ABORTED|RESULT: (?:error|shortMsg)=)/m);
          const detail = failure >= 0 ? log.slice(failure) : log;
          console.error(detail.length > 6000 ? detail.slice(0, 4500)+'\n…\n'+detail.slice(-1500) : detail);
        }
      } catch (error) {
        console.error(error.message);
      }
      if (!result.passed) {
        console.error('Window focus at failure', result.focus ?? 'unavailable');
      }
      report.results.push(result);
      save();
      console.log(report.results.length + '/' + selected.length, mode, result.passed ? 'PASS' : 'FAIL');
    }
  }
  if (digest(pkg) !== report.sha256.app || digest(pkg + '.test') !== report.sha256.test)
    throw new Error('The APKs changed during this run.');
  report.complete = report.results.length === report.requested;
  save();
  const successes = report.results.filter(r => r.passed).length;
  console.log(successes + '/' + selected.length + ' passed');
  if (successes !== report.requested || !report.complete) process.exitCode = 1;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) main();
