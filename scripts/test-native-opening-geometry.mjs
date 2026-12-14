import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import opening from './NativeSceneOpeningAssets.cjs';

const native = readFileSync(new URL(
    '../app/src/main/java/com/havalh6/viewer/NativeSceneModel.java', import.meta.url), 'utf8');
function nativeNames(identifier) {
    const declaration = native.match(new RegExp(`\\b${identifier}\\s*=\\s*\\{([^}]+)\\}`));
    assert.ok(declaration, `${identifier} is defined in the native model`);
    return [...declaration[1].matchAll(/"([^"]+)"/g)].map(match => match[1]);
}

const origin = [10, 20, 30], scale = 2;
const triangle = (node, x, y, z) => Object.freeze({
    node, world: new Float32Array([x, y, z, x+1, y, z, x, y+1, z]), indices: new Uint16Array([0, 1, 2]),
});
function fixture(nodes, scene, triangles) {
    const body = Object.freeze({origin, scale, triangles: Object.freeze(triangles)});
    const json = {
        nodes, scenes: [scene],
        meshes: [{primitives: [{attributes: {POSITION: 0}}]}, {primitives: [{attributes: {POSITION: 1}}]}],
        accessors: [{min: [0, -1, -1], max: [2, 1, 1]}, {min: [-1, 0, -1], max: [1, 4, 1]}],
    };
    return opening.prepare({json}, body);
}

function expected(triangle, axis, angle, pivot) {
    const result = new Float32Array(triangle.world);
    const [u, v] = axis === 'y' ? [2, 0] : [0, 1];
    for (let i = 0; i < result.length; i += 3) {
        const x = result[i+u] - pivot[u], y = result[i+v] - pivot[v];
        result[i+u] = pivot[u] + x*Math.cos(angle) - y*Math.sin(angle);
        result[i+v] = pivot[v] + x*Math.sin(angle) + y*Math.cos(angle);
    }
    return result;
}

function checkPose(pose, all, moving, axis, angle, pivot) {
    const opened = pose.triangles;
    assert.equal(opened.length, all.length);
    opened.forEach((entry, i) => {
        const original = all[i];
        if (!moving.has(original.node) || angle === 0) {
            assert.equal(entry, original, `node ${original.node} retains its closed triangles`);
            return;
        }
        assert.equal(entry.indices, original.indices);
        expected(original, axis, angle, pivot).forEach((coordinate, component) => {
            assert.ok(Math.abs(entry.world[component] - coordinate) < 1e-5,
                `node ${original.node} component ${component} rotates about the correct hinge`);
        });
    });
    for (const [axis, component] of [['X', 0], ['Y', 1], ['Z', 2]]) {
        const values = opened.flatMap(({world}) => Array.from(world).filter((_, index) => index % 3 === component));
        assert.equal(pose[`min${axis}`], Math.min(...values));
        assert.equal(pose[`max${axis}`], Math.max(...values));
    }
    assert.equal(pose.depth, pose.maxZ-pose.minZ);
    assert.equal(pose.height, pose.maxY-pose.minY);
}

const trunk = 4;
const corners = nativeNames('CORNERS');
const hevNodes = [{children: [1], translation: origin, rotation: [Math.SQRT1_2, 0, 0, Math.SQRT1_2]},
    {name: 'Hinge_FL', scale: [2, 2, 2], translation: [1, 2, 3], children: [2]},
    {children: [3]}, {mesh: 0}, {name: 'static', mesh: 0}];
const hevTriangles = [triangle(3, 5, 2, 4), triangle(4, -2, 0, -1)];
const hevPose = fixture(hevNodes, {nodes: [0, 4]}, hevTriangles);
const closed = Array.from(hevTriangles[0].world);
checkPose(hevPose(0, 0), hevTriangles, new Set([3]), 'z', 0, [2, -6, 4]);
checkPose(hevPose(0, .5), hevTriangles, new Set([3]), 'z', -.35, [2, -6, 4]);
checkPose(hevPose(0, 1), hevTriangles, new Set([3]), 'z', -.7, [2, -6, 4]);
assert.deepEqual(Array.from(hevTriangles[0].world), closed, 'poses leave the rest coordinates intact');

const gtDoors = nativeNames('GT_DOORS');
const gtTrunk = nativeNames('GT_TRUNK');
const gtNodes = gtDoors.map(name => ({name, translation: origin, mesh: 0}));
gtNodes.push(...['LF', 'RF', 'LB', 'RB'].map(side => ({name: `door_${side}_trim`, mesh: 0})));
gtNodes.push(...gtTrunk.map(name => ({name, translation: origin, mesh: 0})));
const glass = gtNodes.findIndex(({name}) => name === '54_trunk_glass');
gtNodes[glass].mesh = 1;
gtNodes.push({name: 'chassis_RF', mesh: 0});
const gtTriangles = gtNodes.map((_, index) => triangle(index, 2, 1, index % 2 ? -2 : 2));
gtTriangles.splice(glass, 1); // Caster excludes this glass, but it still defines the trunk pivot.
const gtPose = fixture(gtNodes, {nodes: gtNodes.map((_, index) => index)}, gtTriangles);
const together = gtPose([0, 1, 2, 3], 1);
for (const [panel, corner] of corners.entries()) {
    const left = corner.endsWith('L');
    const single = gtPose(panel, 1);
    checkPose(single, gtTriangles, new Set([panel, panel+4]), 'y', left ? -.7 : .7,
        [0, 0, left ? 1.99 : -1.99]);
    for (const i of [panel, panel+4]) assert.deepEqual(together.triangles[i].world, single.triangles[i].world);
}
assert.equal(together.triangles[8], gtTriangles[8], 'the hatch stays closed when all four doors move');
const lid = new Set(gtTrunk.map((_, index) => 8 + index));
checkPose(gtPose(trunk, .5), gtTriangles, lid, 'z', .525, [-2, 8, 0]);
checkPose(gtPose(trunk, 1), gtTriangles, lid, 'z', 1.05, [-2, 8, 0]);
console.log('Native opening geometry preserves the closed frame and rotates only the selected door or tailgate');
