import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createRequire} from 'node:module';
import {test} from 'node:test';
import vm from 'node:vm';

const require = createRequire(import.meta.url);
const source = readFileSync(new URL('./NativeSceneTyreBands.cjs', import.meta.url), 'utf8');
function load(code = source) {
    const module = {exports: {}};
    vm.compileFunction(code, ['module', 'require'])(module, require);
    return module.exports.splitTyre;
}
const splitTyre = load();

function fixture() {
    const xyz = new Float32Array([-1, 0, 0, 0, 0, 0, 0, 1, 0, 1, 0, 0, 3, 0, 0]);
    const normals = new Float32Array([0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0]);
    const indices = new Uint16Array([2, 0, 1, 1, 3, 2, 3, 4, 2]);
    const low = new Float32Array(xyz.length), high = new Float32Array(xyz.length);
    low[11] = .5;
    high[11] = 1.5;
    return {geometry: {xyz, normals, indices}, targets: [low, high], fractions: [0, .25, .75, 1]};
}

function close(actual, expected) {
    assert.ok(Math.abs(actual - expected) < 1e-6, `${actual} vs ${expected}`);
}

function verifySplit(split) {
    const {geometry, targets, fractions} = fixture();
    const before = {xyz: geometry.xyz.slice(), normals: geometry.normals.slice(), indices: geometry.indices.slice()};
    const {fixed, bands} = split(geometry, targets, fractions);
    assert.equal(fixed.xyz, geometry.xyz);
    assert.equal(fixed.normals, geometry.normals);
    assert.deepEqual([...fixed.indices], [2, 0, 1]);
    assert.equal(bands.length, 5);
    const base = bands[0];
    assert.deepEqual([...base.xyz], [0, 0, 0, 1, 0, 0, 0, 1, 0, 3, 0, 0]);
    assert.deepEqual([...base.normals], [0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0]);
    assert.deepEqual([...base.indices], [0, 1, 2, 1, 3, 2]);
    for (let i = 0; i < fractions.length; i++) {
        const band = bands[i + 1];
        const h = .5 + fractions[i];
        assert.equal(band.indices, base.indices, 'All bands reuse the same local index array');
        assert.deepEqual([...band.xyz], [0, 0, 0, 1, 0, h, 0, 1, 0, 3, 0, 0]);
        // Both copies of each shared vertex keep identical positions and authored normals.
        for (const [local, original] of [[0, 1], [2, 2]]) {
            assert.deepEqual(band.xyz.slice(local * 3, local * 3 + 3), fixed.xyz.slice(original * 3, original * 3 + 3));
            assert.deepEqual(band.normals.slice(local * 3, local * 3 + 3), fixed.normals.slice(original * 3, original * 3 + 3));
        }
        // The moved vertex sees two faces whose raw crosses are (-h,0,1) and (h,3h,2).
        close(band.normals[3], 0);
        close(band.normals[4], h / Math.hypot(h, 1));
        close(band.normals[5], 1 / Math.hypot(h, 1));
        const second = Math.hypot(h, 3 * h, 2);
        close(band.normals[9], h / second);
        close(band.normals[10], 3 * h / second);
        close(band.normals[11], 2 / second);
    }
    assert.deepEqual(geometry, before);
}

test('retains fixed indices and exact base geometry while keeping both sides of the boundary aligned', () => {
    verifySplit(splitTyre);
});

test('outputs valid empty parts and accepts nonindexed input', () => {
    const geometry = {xyz: [0, 0, 0, 1, 0, 0, 0, 1, 0], normals: [0, 0, 1, 0, 0, 1, 0, 0, 1]};
    const low = new Float32Array(9), high = new Float32Array(9);
    const still = splitTyre(geometry, [low, high], [0, .25, .75, 1]);
    assert.deepEqual([...still.fixed.indices], [0, 1, 2]);
    assert.equal(still.bands.length, 5);
    for (const band of still.bands) assert.equal(band.indices.length, 0);
    low[0] = -1;
    high[0] = 1;
    const cancelling = splitTyre(geometry, [low, high], [.5, .5, .5, .5]);
    assert.deepEqual([...cancelling.fixed.indices], [0, 1, 2]);
    const moving = splitTyre(geometry, [low, high], [0, .25, .75, 1]);
    assert.equal(moving.fixed.indices.length, 0);
    assert.ok(moving.fixed.xyz instanceof Float32Array && moving.fixed.normals instanceof Float32Array);
    for (const band of moving.bands) assert.deepEqual([...band.indices], [0, 1, 2]);
});

test('promotes original indices independently of the compact local band indices', () => {
    const count = 65537;
    const geometry = {xyz: new Float32Array(count * 3), normals: new Float32Array(count * 3),
        indices: new Uint32Array([65536, 4, 5, 1, 2, 3])};
    const low = new Float32Array(count * 3), high = new Float32Array(count * 3);
    low[3] = 1;
    const {fixed, bands} = splitTyre(geometry, [low, high], [0, .25, .75, 1]);
    assert.ok(fixed.indices instanceof Uint32Array);
    assert.deepEqual([...fixed.indices], [65536, 4, 5]);
    assert.ok(bands[0].indices instanceof Uint16Array);
    assert.deepEqual([...bands[0].indices], [0, 1, 2]);
});

test('rejects invalid triangles, nonfinite inputs, and incompatible targets and weights', () => {
    const {geometry, targets, fractions} = fixture();
    const [, high] = targets;
    assert.throws(() => splitTyre({...geometry, indices: [0, 1, 8]}, targets, fractions), /triangle index/);
    assert.throws(() => splitTyre({...geometry, indices: [0, 1]}, targets, fractions), /triangle count/);
    assert.throws(() => splitTyre({...geometry, normals: []}, targets, fractions), /NORMAL length/);
    assert.throws(() => splitTyre(geometry, [[], high], fractions), /endpoint length/);
    assert.throws(() => splitTyre(geometry, targets, [-.1, .25, .75, 1]), /interpolation fraction/);
    high[0] = NaN;
    assert.throws(() => splitTyre(geometry, targets, fractions), /endpoint value/);
});

test('regression controls catch any-vertex partition errors and loss of boundary and weighted normals', () => {
    const allMustMove = source.replace('moves[a] || moves[b] || moves[c]', 'moves[a] && moves[b] && moves[c]');
    const detachedBoundary = source.replace('if (shared[source[vertex]]) continue;', '');
    const firstFaceOnly = source.replace('i < indices.length; i += 3', 'i < Math.min(3, indices.length); i += 3');
    for (const code of [allMustMove, detachedBoundary, firstFaceOnly]) {
        assert.notEqual(code, source);
        assert.throws(() => verifySplit(load(code)), {name: 'AssertionError'});
    }
});
