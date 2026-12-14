import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import { test } from 'node:test';
import ground from './NativeSceneGroundAssets.cjs';

function plate(left, right, near, far, height, indexed = true) {
    const vertices = [
        [left, height, near], [right, height, near],
        [right, height, far], [left, height, far]
    ];
    const faces = [0, 1, 2, 2, 3, 0];
    if (indexed) return {xyz: vertices.flat(), indices: Uint16Array.from(faces)};
    return {xyz: faces.map(index => vertices[index]).flat(), indices: null};
}

function scene(primitives) {
    return {json: {scenes: [{nodes: [0]}], nodes: [{mesh: 0}], meshes: [{primitives}]}};
}

const decode = primitive => primitive;

function close(actual, expected, tolerance = 1e-6) {
    assert(Math.abs(actual - expected) <= tolerance, `expected ${actual} within ${tolerance} of ${expected}`);
}

test('builds bounds from transformed opaque triangles in the active hierarchy', () => {
    const indexed = plate(0, 2, -2, 2, 0);
    const unindexed = plate(2, 3, -1, 2, 1, false);
    const rejected = {xyz: [-500, 200, 0, 500, 200, 0]};
    const turn = Math.SQRT1_2;
    const glb = {json: {
        scene: 1,
        scenes: [{nodes: [6]}, {nodes: [0, 2, 4]}],
        nodes: [
            {translation: [7, 8, 9], rotation: [0, turn, 0, turn], scale: [2, 3, 1], children: [1]},
            {mesh: 0, matrix: [.5, 0, 0, 0, 0, 2, 0, 0, 0, 0, 1, 0, 1, 1, -2, 1]},
            {name: 'Floor.001', mesh: 1, children: [3]},
            {mesh: 1},
            {extensions: {KHR_node_visibility: {visible: false}}, mesh: 1, children: [5]},
            {mesh: 1},
            {name: 'Inactive scene prop', mesh: 1}
        ],
        meshes: [
            {primitives: [indexed, unindexed, {...rejected, material: 0},
                {...rejected, material: 1}, {...rejected, mode: 1}]},
            {primitives: [rejected]}
        ],
        materials: [{name: 'Windshield'}, {name: 'Backdrop.002'}]
    }};
    const decoded = [];
    const body = ground.geometry(glb, primitive => {
        decoded.push(primitive);
        return primitive;
    });

    assert.deepEqual(decoded, [indexed, unindexed]);
    close(body.height, 7.5);
    close(body.depth, 3.75);
    const [bottom, top] = body.triangles;
    assert.deepEqual(bottom.indices, Uint16Array.of(0, 1, 2, 2, 3, 0));
    assert.equal(top.indices, null);
    const expected = [
        [-2.5, 0, 1.875, -2.5, 0, -.625, 2.5, 0, -.625, 2.5, 0, 1.875],
        [-1.25, 7.5, -.625, -1.25, 7.5, -1.875, 2.5, 7.5, -1.875,
            2.5, 7.5, -1.875, 2.5, 7.5, -.625, -1.25, 7.5, -.625]
    ];
    for (const [i, {world}] of body.triangles.entries()) {
        assert.equal(world.length, expected[i].length);
        world.forEach((value, j) => close(value, expected[i][j]));
    }
});

test('rejects a hierarchy with absent nodes or an ancestor cycle', () => {
    const glb = scene([plate(-1, 1, -1, 1, 0)]);
    glb.json.nodes[0].children = [1];
    assert.throws(() => ground.geometry(glb, decode), /Invalid ground caster hierarchy/);
    glb.json.nodes.push({children: [0]});
    assert.throws(() => ground.geometry(glb, decode), /Invalid ground caster hierarchy/);
});

test('rejects malformed positions, triangle counts, and indices', () => {
    const {xyz} = plate(-1, 1, -1, 1, 0);
    for (const primitive of [{}, {xyz: []}, {xyz: [1, 2]}, {xyz}, {xyz, indices: [0, 1]}]) {
        assert.throws(() => ground.geometry(scene([primitive]), decode), /Invalid ground caster triangles/);
    }
    for (const indices of [[], [0, -1, 2], [0, 1.5, 2], [0, 1, 4], [0, 1, Infinity], [0, 1, NaN]]) {
        assert.throws(() => ground.geometry(scene([{xyz, indices}]), decode), /Invalid ground caster index/);
    }
});

test('rejects zero dimensions and nonfinite caster coordinates', () => {
    const flat = plate(-1, 1, -1, 1, 0);
    for (const primitives of [[], [flat],
        [plate(0, 0, -1, 1, 0), plate(0, 0, -1, 1, 1)],
        [plate(-1, 1, 0, 0, 0), plate(-1, 1, 0, 0, 1)]
    ]) {
        assert.throws(() => ground.geometry(scene(primitives), decode), /No ground caster volume/);
    }
    for (const invalid of [NaN, Infinity, -Infinity, 1e40]) {
        const glb = scene([{...flat, xyz: [invalid, ...flat.xyz.slice(1)]}, plate(-1, 1, -1, 1, 1)]);
        assert.throws(() => ground.geometry(glb, decode), /Nonfinite ground caster/);
    }
    const glb = scene([flat, plate(-1, 1, -1, 1, 1)]);
    for (const scale of [[1e-320, 1, 1], [1e-30, 1e20, 1]]) {
        glb.json.nodes[0].scale = scale;
        assert.throws(() => ground.geometry(glb, decode), /No ground caster volume/);
    }
});

test('encodes ordered light and contact layers with ground falloff and the correct orientation', () => {
    const {SIZE, SOFTNESS} = ground;
    assert.equal(SIZE, 128);
    assert.deepEqual(SOFTNESS, [.25, 1, 2, 3, 4]);

    const tallHeight = 3.4;
    const body = ground.geometry(scene([
        plate(-2.5, -.75, .55, 1.5, 0),
        plate(-2.5, -.75, .55, 1.5, .45),
        plate(-.55, .55, .55, 1.5, .3, false),
        plate(.75, 2.5, -1.5, -.55, tallHeight)
    ]), decode);
    const packed = ground.encode(body);
    const pixels = SIZE * SIZE;
    assert.equal(packed.length, 16 + 10 * pixels);
    assert.deepEqual(packed.subarray(0, 16),
        Buffer.from([0x49, 0x47, 0x52, 0x44, 0, 0, 0, 1, 0, 0, 0, 128, 0, 0, 0, 5]));
    const texture = (level, contact) => {
        const offset = 16 + (2 * level + Number(contact)) * pixels;
        return packed.subarray(offset, offset + pixels);
    };
    for (const [level, softness] of SOFTNESS.entries()) {
        assert.deepEqual(texture(level, false), ground.layer(body, softness, true));
        assert.deepEqual(texture(level, true), ground.layer(body, softness, false));
    }

    // Row zero represents negative Z, and column zero represents negative X.
    const at = (layer, x, z) => layer[SIZE * Math.floor((z / 6 + .5) * SIZE)
        + Math.floor((x / 9 + .5) * SIZE)];
    const contact = texture(0, true);
    assert.equal(at(contact, -1.6, 1), 255);
    close(at(contact, 0, 1), 255 * (.5 ** 1.5), 1);
    assert.equal(at(contact, 1.6, -1), 0);
    assert.equal(at(contact, -1.6, -1), 0);
    assert.equal(at(contact, 1.6, 1), 0);

    const sharp = texture(0, false);
    assert(at(sharp, 1.6, -1) > 0);
    assert.equal(at(sharp, 1.6, 1), 0);
    let coverage = 0, projectedX = 0, projectedZ = 0;
    for (let row = 0; row < SIZE; row++) {
        const z = 6 * ((row + .5) / SIZE - .5);
        if (z >= .25) continue;
        for (let column = 0; column < SIZE; column++) {
            const x = 9 * ((column + .5) / SIZE - .5);
            if (x <= .1) continue;
            const weight = sharp[row * SIZE + column];
            coverage += weight;
            projectedX += weight * x;
            projectedZ += weight * z;
        }
    }
    assert(coverage > 0);
    const displacement = .0513 * tallHeight;
    close(projectedX / coverage, (.75 + 2.5) / 2 - displacement, .055);
    close(projectedZ / coverage, (-1.5 - .55) / 2 + displacement, .055);

    const soft = texture(SOFTNESS.length - 1, false);
    assert.equal(at(sharp, -2.8, 1), 0);
    assert(at(soft, -2.8, 1) > 0);
    assert(at(soft, -2.8, 1) > at(soft, -3, 1));
    assert(at(soft, -1.6, 1) < at(sharp, -1.6, 1));
});

test('packs the v2 opening tile in RGBA order for each texel', () => {
    const pixels = ground.SIZE ** 2;
    const layers = [12, 34, 56, 78].map(value => Buffer.alloc(pixels, value));
    const samples = new Map([
        [0, [0, 39, 162, 255]],
        [1, [220, 84, 255, 16]],
        [pixels-1, [9, 129, 48, 195]]
    ]);
    for (const [pixel, channels] of samples) {
        channels.forEach((value, channel) => { layers[channel][pixel] = value; });
    }
    const tile = ground.packOpeningTile(...layers);
    assert.equal(tile.length, pixels*4);
    for (const [pixel, channels] of samples) {
        assert.deepEqual(tile.subarray(pixel*4, pixel*4+4), Buffer.from(channels));
    }
    assert.deepEqual(tile.subarray(8, 12), Buffer.from([12, 34, 56, 78]));
});

test('adds only the excess individual travel to the collective door shadow', () => {
    const shader = readFileSync(new URL('../app/src/main/materials/ground-motion.mat', import.meta.url), 'utf8');
    const bindings = [...shader.matchAll(/blendPanel\(uv, (\d\.0), ([\w.]+), ([\w.]+), closed, darken, lighten\);/g)]
        .map(([, tile, progress, base]) => [Number(tile), progress, base]);
    assert.deepEqual(bindings, [
        [1, 'doors.x', 'least'], [2, 'doors.y', 'least'],
        [3, 'doors.z', 'least'], [4, 'doors.w', 'least'],
        [5, 'settings.x', '0.0'],
    ]);

    // At a texel covered only by FL, its extra half-to-full travel must be
    // added in full even with the other three doors held at half travel.
    assert.match(shader, /panelOpacity\(poses, closed, level\) - panelOpacity\(poses, closed, commonLevel\)/);
    assert.match(shader, /texture\(materialParams_floorMap, uv \+ vec2\(0\.0, 6\.0 \/ 7\.0\)\)/);
    assert.match(shader, /vec2 change = panelOpacity\(poses, closed, least\) - closed;/);
    assert.match(shader, /darken \+= max\(vec2\(0\.0\), change\);\s*lighten \+= min\(vec2\(0\.0\), change\);/);
});
