// Read-only sampling of an already visible launcher. Keep the head unit's
// counters intact and use Android's uptime clock, which excludes suspend.
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {resolve} from 'node:path';
import {setTimeout as sleep} from 'node:timers/promises';
import {fileURLToPath} from 'node:url';
import {parseArgs} from 'node:util';
import {activityLayer, fullPresentation, motionHistory, syncPeriod} from './android9-presentation.mjs';

const targets = new Map([
  ['home', 'com.havalh6.impulsenative/com.havalh6.impulsenative.NativeHomeActivity'],
  ['viewer', 'com.havalh6.viewer/com.havalh6.viewer.MainActivity'],
  ['preview', 'com.havalh6.viewer.nativepreview/com.havalh6.viewer.MainActivity'],
]);

function number(dump, pattern) {
  const n = Number(pattern.exec(dump)?.[1]);
  assert(Number.isSafeInteger(n), 'Missing Android 9 counter ' + pattern);
  return n;
}

function counters(raw, pkg) {
  const header = /^\*\* Graphics info for pid (\d+) \[([^\]]+)\]/gm;
  const rows = [...raw.matchAll(header)];
  assert(rows.length === 1 && rows[0][2] === pkg, 'Expected one launcher process');
  return {
    pid: rows[0][1],
    since: number(raw, /^Stats since:\s+(\d+)ns/m),
    uptimeMs: number(raw, /^Uptime:\s+(\d+)/m),
    frames: number(raw, /^Total frames rendered:\s+(\d+)/m),
    misses: number(raw, /^Number Frame deadline missed:\s+(\d+)/m),
  };
}

export async function observe(args, run = execFileSync, wait = sleep) {
  const {values: {serial, target}} = parseArgs({args, options: {
    serial: {type: 'string'}, target: {type: 'string', default: 'home'},
  }});
  assert(serial?.trim() && targets.has(target), 'Use --serial DEVICE [--target home|viewer|preview]');
  const shell = (...words) => run('adb', ['-s', serial, 'shell', ...words],
    {encoding: 'utf8', timeout: 10000, maxBuffer: 4*1024*1024}).trim();
  assert.equal(shell('getprop', 'ro.build.version.sdk'), '28', 'Expected Android 9');
  const activity = targets.get(target);
  const pkg = activity.split('/')[0];
  function visibleLayer() {
    const focus = shell('dumpsys', 'window', 'windows').split(/\r?\n/).find(s => s.includes('mCurrentFocus='));
    assert(focus?.includes(' '+pkg+'/'), 'Selected launcher is not in the foreground');
    return activityLayer(shell('dumpsys', 'SurfaceFlinger', '--list'), activity);
  }
  const layer = visibleLayer();
  const read = () => counters(shell('dumpsys', 'gfxinfo', pkg), pkg);
  const syncHz = () => +(1e9/syncPeriod(shell('dumpsys', 'SurfaceFlinger', '--dispsync'))).toFixed(2);
  const syncStartHz = syncHz();
  const before = read();
  const start = performance.now();
  const sample = () => shell('dumpsys', 'SurfaceFlinger', '--latency', layer);
  const history = await motionHistory(sample, start, wait);
  await wait(Math.max(0, start+10000-performance.now()));
  const after = read();
  // Include a buffer past the right boundary to detect truncated history.
  await wait(100);
  history.push(sample());
  const syncEndHz = syncHz();
  assert.equal(visibleLayer(), layer, 'Activity layer changed');
  assert(before.pid === after.pid && before.since === after.since, 'Process or counters restarted');
  const elapsedMs = after.uptimeMs - before.uptimeMs;
  const rendered = after.frames - before.frames;
  const missed = after.misses - before.misses;
  assert(elapsedMs >= 9900 && elapsedMs <= 10500 && rendered >= 0 && missed >= 0,
    'Inconsistent measurement interval or counters');
  const memory = shell('dumpsys', 'meminfo', pkg);
  const pssKiB = number(memory, /^\s*TOTAL:\s+(\d+)\b/m);
  assert(pssKiB > 0 && memory.includes('['+pkg+']') && memory.includes('pid '+after.pid+' '),
    'Memory sample does not match the launcher');
  const result = {target, elapsedMs, rendered, missed, syncStartHz, syncEndHz,
    launcherPssMiB: +(pssKiB/1024).toFixed(2)};
  try {
    const window = fullPresentation(history, before.uptimeMs*1e6, after.uptimeMs*1e6, 1);
    result.presentation = {frames: window.frames, fps: window.fps, longIntervals: window.longIntervals,
      refreshPeriodNs: window.periodNs};
  } catch (error) {
    if (!(error instanceof assert.AssertionError)) throw error;
    result.presentation = null;
    result.unavailable = error.message;
  }
  return result;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  console.log(JSON.stringify(await observe(process.argv.slice(2)), null, 2));
}
