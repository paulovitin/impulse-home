import assert from 'node:assert/strict';
import {compare, gestureCadence, measure, orbitError} from './compare-native-motion.mjs';

const sample = (time, position) => [time, position];
const open = [sample(0, 0), sample(100, .5), sample(200, 1)];
const close = [sample(0, 1), sample(80, .6), sample(160, .2), sample(200, 0)];
const same = compare(open, close, 1).metrics;
assert.equal(same.meanPp, 0);
assert.equal(same.peakPp, 0);
assert.equal(same.native.t50, 100);
assert.equal(same.native.t90, 180);
assert.equal(same.native.t99, 198);
assert.equal(same.web.firstEnd, 200);
const fast = compare(open, [sample(0, 0), sample(100, 1)], 1).metrics;
assert.equal(fast.peakPp, 50);
assert.equal(fast.native.t90, 90);
const drag = [sample(0, -2), sample(16,43), sample(32,87.5), sample(48,88)];
const slower = [sample(0,1), sample(24,46), sample(48,90.5), sample(72,90.9)];
assert.deepEqual(orbitError(drag, slower, 1, 90),
  {frames: 3, through99: 2, peakDegrees: .1, peakDegrees99: 0});
assert.ok(compare(drag, slower, 1).metrics.peakPp > 10);
slower[1][1] += 5;
assert.equal(orbitError(drag, slower, 1, 90).peakDegrees99, 5);
assert.throws(() => orbitError(drag, slower.slice(0, 2), 1, 90), /Incomplete orbit/);
assert.throws(() => compare(open, [sample(0, 1), sample(100, 1)], 1), /Stationary/);
assert.throws(() => measure({views: {}}, () => []), /desktop/);
const probes = [20,40,60,80,100];
const timing = {
  startNs:4e9,endNs:4.2e9,syncStartNs:20e6,syncEndNs:20e6,skipped:1,deferred:0,
  vsyncProbeSubmitNs:probes.map(ms=>[4e9+(ms-4)*1e6,4e9+ms*1e6,3e6]),
  layerHistory:['16666666',...[0,20,20,40,80,100].map(ms=>'0 '+(4e9+ms*1e6)+' 0')].join('\n'),
};
const poses = [[0],...probes.map(ms=>[ms])];
const stats = gestureCadence(timing,poses,4);
assert.deepEqual([stats.vsyncHz,stats.probeHz,stats.layerHz],[50,50,33.333]);
assert.deepEqual([stats.presentations,stats.duplicates,stats.submitMs.p99,stats.beforeSubmitMs.p50],[3,1,3,1]);
for (const spoil of [t=>t.vsyncProbeSubmitNs.pop(),t=>t.startNs+=2e6,
    t=>t.vsyncProbeSubmitNs[2][0]=4e9,t=>t.layerHistory='16666666',t=>t.deferred=-1]) {
  const invalid=structuredClone(timing);
  spoil(invalid);
  assert.throws(()=>gestureCadence(invalid,poses,4),assert.AssertionError);
}
const row = [0, 0, 0, 15, 0, 0, 0, 0, 0, 0, 0, 0];
const reference = {views: {'phev34-drag': {desk: 1, frames: [row, [100, 90, ...row.slice(2)]]}}};
assert.throws(() => measure(reference, () => [row]), /Missing trace/);
assert.throws(() => measure(reference, () => [row, [-1, 90, ...row.slice(2)]]), /Invalid time/);
const original = reference.views['phev34-drag'];
reference.views['phev34-dragRepeat'] = original;
assert.throws(() => measure(reference, () => original.frames), /Missing repeat/);
for (const model of ['hev', 'phev19', 'gt']) reference.views[model + '-dragRepeat'] = original;
assert.throws(() => measure(reference, key => key.endsWith('Repeat')
  ? [[0, 1, ...row.slice(2)], original.frames.at(-1)] : original.frames), /Different starting camera/);
assert.throws(() => measure(reference, key => key.endsWith('Repeat') ? [] : original.frames), /Missing trace/);
console.log('Native motion interpolation, endpoints and incomplete traces OK');
