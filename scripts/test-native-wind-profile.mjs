import assert from 'node:assert/strict';
import wind from './NativeSceneWindAssets.cjs';

const shape = {points: [-2, .5, 0, -1, 1.3, 0, 0, 2, 0, 1, 1.5, 0, 2, .8, 0]};
const forbidden = {points: [-500, 100, 0, 500, 100, 0]};
const glb = {json: {
    scene: 0,
    scenes: [{nodes: [0, 2]}, {nodes: [3]}],
    nodes: [
        {translation: [4, .5, 0], children: [1]},
        {mesh: 0, matrix: [1, 0, 0, 0, 0, 2, 0, 0, 0, 0, 1, 0, 1, 1, 0, 1]},
        {name: 'Floor', mesh: 1},
        {name: 'Inactive prop', mesh: 1}
    ],
    meshes: [{primitives: [shape]}, {primitives: [forbidden]}]
}};
const profile = wind.profile(glb, primitive => primitive.points);
assert.equal(profile.sampled, 5);
assert.equal(profile.start, 2.9);
assert.equal(profile.end, 7.1);
assert(Math.max(...profile.heights) > 4 && Math.max(...profile.heights) < 6);
const packed = wind.encode(profile);
assert.equal(packed.length, 240);
assert.equal(packed.toString('ascii', 0, 4), 'IWIN');
assert.equal(packed.readUInt32BE(4), 1);
const altered = wind.profile(glb, primitive => primitive.points.map((value, i) => i === 7 ? value + 1 : value));
assert.notDeepEqual(altered.heights, profile.heights);
assert.throws(() => wind.profile(glb, () => []), /Missing mesh positions/);
assert.throws(() => wind.profile(glb, () => [0, NaN, 0]), /Nonfinite/);
assert.throws(() => wind.profile({json: {...glb.json, scenes: [{nodes: [2]}]}}, p => p.points), /No vehicle silhouette/);
console.log('Native wind profile: world transforms, inactive nodes, skipped floor, changing roof, invalid geometry and binary contract OK');
