// Importing the runner here must never contact adb.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {checks, focusedWindow, passed} from './native-checks.mjs';
import {mergeChecks} from './merge-native-checks.mjs';

const file = '../app/src/androidTest/java/com/havalh6/viewer/NativeBenchmark.java';
const source = readFileSync(new URL(file, import.meta.url), 'utf8');
const modes = new Set([...source.matchAll(/requested\.equals\("(\w+)"\)/g)].map(match => match[1]));
modes.delete('streakperf'); // A paired performance run has separate validation.
modes.delete('portref'); // Screenshots for port-reference.mjs, not a check.
const entries = Object.values(checks).flat();
assert.equal(entries.length, new Set(entries).size);
assert.deepEqual(new Set(entries), modes);
assert.equal(entries[entries.indexOf('desktopcamera') + 1], 'driving');
const result = 'INSTRUMENTATION_RESULT: result=PASS';
const exit = 'INSTRUMENTATION_CODE: -1';
const focusLine = 'INSTRUMENTATION_RESULT: focus=';
for (const focus of ['ImmersiveModeConfirmation', 'com.example/.ExampleActivity', 'none', 'unknown']) {
  assert.equal(focusedWindow('error\n' + focusLine + focus + '\r\n' + exit), focus);
}
assert.equal(focusedWindow(focusLine + 'private title'), 'unavailable');
assert.equal(focusedWindow('INSTRUMENTATION_FAILED: Process crashed'), 'unavailable');
assert(passed(result + '\n' + exit));
assert(passed('INSTRUMENTATION_STATUS_CODE: 1\r\n' + result + '\r\n' + exit + '\r\n'));
for (const broken of [
  result, exit, 'INSTRUMENTATION_STATUS: result=PASS\n' + exit, result + '\nINSTRUMENTATION_CODE: 0',
  'INSTRUMENTATION_RESULT: error=failed\n' + result + '\n' + exit,
  result + '\n' + exit + '\nINSTRUMENTATION_FAILED: Process crashed',
]) assert(!passed(broken), broken);
const batch = {
  date:'2026-12-13T10:00:00Z', sdk:'28', display:'1920x720', density:'160',
  sha256:{app:'a'.repeat(64),test:'b'.repeat(64)}, complete:true, requested:entries.length,
  results:Object.entries(checks).flatMap(([group, list]) => list.map(mode => ({group,mode,passed:true}))),
};
const part = {...batch, requested:1, date:'2026-12-13T11:00:00Z', results:[batch.results[0]]};
const failed = {...part, results:[{...part.results[0],passed:false}]};
assert.deepEqual(mergeChecks([batch]).modes,entries);
assert.deepEqual(mergeChecks([part,{...failed,date:batch.date},
  {...batch,date:'2026-12-13T09:00:00Z'}]).failedBeforeRetry,[entries[0]]);
assert.throws(()=>mergeChecks([failed,batch]), /Missing or failed/);
assert.throws(()=>mergeChecks([part]), /Missing or failed/);
assert.throws(()=>mergeChecks([batch,batch]), /duplicate run/);
for (const spoil of [d=>d.sha256.test='c'.repeat(64),d=>d.sha256.app='d'.repeat(64),
  d=>d.complete=false,d=>d.requested++,d=>d.density='240',d=>d.results[0].passed='true',
  d=>d.results[0].group='desktop',d=>d.results[1]=d.results[0]]) {
  const invalid=structuredClone(batch);
  spoil(invalid);
  assert.throws(()=>mergeChecks([invalid,part]),assert.AssertionError);
}
console.log('Native Android check inventory, coverage and instrumentation results OK');
