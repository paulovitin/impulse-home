import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import {createRequire} from 'node:module';

const require = createRequire(import.meta.url);
const source = fs.readFileSync(new URL('./NativeSceneRimAssets.cjs',import.meta.url),'utf8');
function loadRim(text) {
    const module = {exports: {}};
    vm.compileFunction(text,['require','module'])(require,module);
    return module.exports.rimProfile;
}

function annulus(count, outer, inner, z, forward = true) {
    const xyz = [], indices = [];
    for (let i = 0; i < count; i++) {
        const t = i*2*Math.PI/count;
        xyz.push(outer*Math.cos(t),outer*Math.sin(t),z,inner*Math.cos(t),inner*Math.sin(t),z);
        const a = 2*i, b = 2*((i+1)%count);
        indices.push(...(forward ? [a,b,b+1,a,b+1,a+1] : [a,b+1,b,a,a+1,b+1]));
    }
    return {xyz, indices};
}

function fixture(geometry, parent = {}, doubleSided = false) {
    const primitives = geometry.map(geo => ({geo, material: 0}));
    return {
        json: {scenes: [{nodes: [0]}], nodes: [{...parent,children: [1]}, {mesh: 0}],
            meshes: [{primitives}], materials: [{doubleSided}]}
    };
}

const decode = primitive => primitive.geo;

function point(m,x,y,z) {
    return [m[0]*x+m[4]*y+m[8]*z+m[12],
        m[1]*x+m[5]*y+m[9]*z+m[13], m[2]*x+m[6]*y+m[10]*z+m[14]];
}

function close(actual, expected) { assert.ok(Math.abs(actual-expected) < 2e-6, actual+' vs '+expected); }

const front = annulus(128,2,1.6,.25);
const back = annulus(64,2,1.6,-.25,false);
const hub = {xyz: [-.4,-.4,.12, .4,-.4,.12, 0,.4,.12]};
const isolatedTip = {xyz: [1.92,.002,.60, 1.92,.007,.60, 1.91,.006,.60]};

function testCenter(rimProfile) {
    const withHub = rimProfile(fixture([front,back,hub]),decode);
    close(withHub.outerZ,.125);
    close(withHub.halfSpan,.125);
    close(withHub.centerRayZ,.06);
    const withoutHub = rimProfile(fixture([front,back]),decode);
    close(withoutHub.centerRayZ,-.125);
}

function testOrientation(rimProfile) {
    // Rotation -90° about Y places the outside face on negative world X.
    const asset = fixture([front,back,hub],{translation: [5,2,-3],rotation: [0,-Math.SQRT1_2,0,Math.SQRT1_2],scale: [2,2,2]});
    const result = rimProfile(asset,decode);
    const outward = point(result.matrix,4.5,2,1);
    close(Math.hypot(outward[0],outward[1]),1);
    close(outward[2],.125);
    close(result.centerRayZ,.06);
    const origin = point(result.matrix,5,2,-3);
    origin.forEach(value => close(value,0));
}

function testLip(rimProfile) {
    const sparseFront = annulus(64,2,1.6,.25);
    const denseBack = annulus(960,2,1.6,-.25,false);
    // Extra front-facing hub points deliberately select the outer face, while
    // the near-barrel percentile is still dominated by rear vertices.
    const inner = annulus(1400,1.2,.7,.19);
    const result = rimProfile(fixture([sparseFront,denseBack,inner]),decode);
    close(result.outerZ,.125);
    const withTip = rimProfile(fixture([front,back,annulus(640,1.2,.7,.24),hub,isolatedTip]),decode);
    const lip = point(withTip.matrix,2,0,.25);
    close(withTip.outerZ,lip[2]);
    assert.ok(point(withTip.matrix,1.92,0,.60)[2] > withTip.outerZ+.15);
}

function testInvalid(rimProfile) {
    assert.throws(() => rimProfile(fixture([{xyz: [0,0,0, 0,0,0, 0,0,0]}]),decode), /radius/);
    assert.throws(() => rimProfile(fixture([{xyz: front.xyz,indices: [0,1,front.xyz.length]}]),decode), /index/);
}

const rimProfile = loadRim(source);
testCenter(rimProfile);
testOrientation(rimProfile);
testLip(rimProfile);
testInvalid(rimProfile);
assert.throws(() => testCenter(loadRim(source.replace(
    'Number.isFinite(center.z) ? center.z : minZ','minZ'))), assert.AssertionError);
assert.throws(() => testOrientation(loadRim(source.replace(
    'sum < 0 ? -1 : 1','1'))), assert.AssertionError);
assert.throws(() => testLip(loadRim(source.replace(
    'outerZ = Math.max(p90, median);','outerZ = p90;'))), assert.AssertionError);
console.log('Rim geometry: synthetic profiles and three negative controls passed');

if (process.argv.length > 2) {
    const {readGlb, decodePrimitive, loadDecoder} = require('./NativeSceneFogAssets.cjs');
    const draco = await loadDecoder();
    const reference = process.env.RIM_REFERENCE_JSON
        ? JSON.parse(fs.readFileSync(process.env.RIM_REFERENCE_JSON,'utf8')) : null;
    let maxDelta = 0;
    for (const file of process.argv.slice(2)) {
        const glb = readGlb(file);
        const cache = new Map();
        const output = rimProfile(glb,primitive => {
            if (!cache.has(primitive)) cache.set(primitive,decodePrimitive(draco,glb,primitive));
            return cache.get(primitive);
        });
        assert.ok(output.matrix.length===16 && output.matrix.every(Number.isFinite));
        assert.ok(Number.isFinite(output.halfSpan) && output.halfSpan > 0);
        assert.ok(Number.isFinite(output.outerZ) && Number.isFinite(output.centerRayZ));
        if (reference) {
            const web = reference[path.basename(file)];
            assert.ok(web,'Reference is missing a catalog entry');
            for (const key of ['matrix','outerZ','halfSpan','centerRayZ']) {
                for (const [i,value] of [output[key]].flat().entries()) {
                    const expected = [web[key]].flat()[i];
                    maxDelta = Math.max(maxDelta,Math.abs(value-expected));
                    assert.ok(Math.abs(value-expected) < 2e-5,'Native and Web differ on '+key);
                }
            }
        }
    }
    console.log('Checked '+(process.argv.length-2)+' local catalog GLBs');
    if (reference) console.log('Maximum absolute difference against Web: '+maxDelta);
}
