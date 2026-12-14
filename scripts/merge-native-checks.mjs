// Offline coverage for one pair of APKs tested in several invocations.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import {checks} from './native-checks.mjs';

export function mergeChecks(reports) {
  assert(reports.length, 'Supply at least one native-checks JSON file');
  const {sdk, display, density, sha256} = reports[0];
  for (const value of [sdk, display, density]) assert(typeof value === 'string' && value.length);
  for (const key of ['app', 'test']) assert.match(sha256[key], /^[a-f0-9]{64}$/);
  assert.notEqual(sha256.app, sha256.test);
  const latest = new Map(), failures = new Set(), batches = [];
  const sorted = [...reports].sort((a,b) => Date.parse(a.date) - Date.parse(b.date));
  let previous = -Infinity;
  for (const run of sorted) {
    const time = Date.parse(run.date);
    assert(Number.isFinite(time) && time > previous, 'Missing or duplicate run timestamp');
    previous = time;
    assert.deepEqual(run.sha256, sha256, 'Different installed APKs');
    assert.deepEqual([run.sdk, run.display, run.density], [sdk, display, density], 'Different emulator settings');
    assert(run.complete === true && run.requested > 0 && run.results.length === run.requested,
      'Incomplete run or missing final APK verification');
    const seen = new Set();
    for (const {group, mode, passed} of run.results) {
      assert(Object.hasOwn(checks, group) && checks[group].includes(mode), 'Unknown group or mode');
      assert(!seen.has(mode), 'Duplicate mode in one run');
      seen.add(mode);
      assert.equal(typeof passed, 'boolean');
      if (!passed) failures.add(mode);
      latest.set(mode, passed);
    }
    batches.push({date: run.date, requested: run.requested});
  }
  const modes = Object.values(checks).flat();
  const unresolved = modes.filter(mode => !latest.get(mode));
  assert(!unresolved.length, 'Missing or failed checks: ' + unresolved.join(', '));
  return {sdk, display, density, sha256, modes, batches, failedBeforeRetry: [...failures]};
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const reports = process.argv.slice(2).map(file => JSON.parse(readFileSync(file, 'utf8')));
  console.log(JSON.stringify(mergeChecks(reports), null, 2));
}
