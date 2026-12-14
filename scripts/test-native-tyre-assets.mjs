import {strict as assert} from 'node:assert';
import {existsSync, readFileSync} from 'node:fs';
import {createRequire} from 'node:module';
import path from 'node:path';
import vm from 'node:vm';

const repoRequire = createRequire(import.meta.url);
const source = readFileSync(new URL('./NativeSceneTyreAssets.cjs', import.meta.url), 'utf8');
function loadTyres(code = source) {
    const mod = {exports: {}};
    vm.compileFunction(code, ['module','require'])(mod,repoRequire);
    return mod.exports.tyreProfile;
}
const profile = loadTyres();
const close = (actual, expected, tolerance = 1e-5) => assert.ok(Math.abs(actual-expected) < tolerance,
    'Expected ' + actual + ' to be within ' + tolerance + ' of ' + expected);

function fixture(scale = 1, thinLip = 0, innerRing = .22) {
    const xyz = [];
    for (const z of [-.1,.1]) for (const radius of [innerRing,.37055]) for (let i = 0; i < 144; i++) {
        const theta = 2*Math.PI*i/144;
        xyz.push(Math.fround(radius*Math.cos(theta)),Math.fround(radius*Math.sin(theta)),Math.fround(z));
    }
    if (thinLip) for (const z of [-.1,.1]) for (let i = 0; i < 16; i++) {
        const theta = 2*Math.PI*i/16;
        xyz.push(Math.fround(thinLip*Math.cos(theta)),Math.fround(thinLip*Math.sin(theta)),Math.fround(z));
    }
    const tyre = {attributes:{POSITION:0},material:0};
    const brake = {attributes:{POSITION:1},material:1};
    const rearDecoy = {attributes:{POSITION:2},material:1};
    const nodes = [{scale:[scale, scale, scale],children:[]}];
    for (const x of [-1.369,1.369]) for (const z of [-.8,.8]) {
        nodes[0].children.push(nodes.length);
        nodes.push({name:'tyre', mesh:0, translation:[x,0,z]});
        nodes[0].children.push(nodes.length);
        nodes.push({name:'BrakeDisks',mesh:x > 0 ? 2 : 1,translation:[x,0,z]});
    }
    const glb = {json:{nodes, scenes:[{nodes:[0]}],
        meshes:[{primitives:[tyre]},{primitives:[brake]},{primitives:[rearDecoy]}],
        materials:[{name:'Tire Top'},{name:'Break'}]}};
    const br = [.01,.01,-.03, 0,.02,.04, 0,.03,.02];
    const decode = mesh => ({xyz:mesh === tyre ? xyz : mesh === brake ? br : [0,0,.7, 0,.02,.6, 0,.03,.5]});
    return {glb,decode,xyz,tyre};
}

function validateSynthetic(measure) {
    const {glb,decode,xyz} = fixture();
    const before = xyz.slice();
    const result = measure(glb,decode);
    close(result.caliper,.04);
    for (let i = 0; i < 4; i++) {
        close(result.radii[i], (i+20)*.0254/2*(21/19)*.99);
        close(result.outerFaces[i],.1);
        close(result.halfSpans[i],.1);
    }
    assert.deepEqual(xyz,before);
    const scaled = fixture(2);
    const largerScene = measure(scaled.glb,scaled.decode);
    for (const key of ['radii','outerFaces','halfSpans']) {
        result[key].forEach((v,i) => close(v,largerScene[key][i]));
    }
    close(largerScene.caliper,result.caliper);
    close(measure(glb,decode,.91).radii[3],result.radii[3]);
}

validateSynthetic(profile);
assert.throws(() => validateSynthetic(loadTyres(source.replace('21 / 19','1'))), /Expected/);
assert.throws(() => validateSynthetic(loadTyres(source.replace('bore\*\.99','bore'))), /Expected/);
assert.throws(() => validateSynthetic(loadTyres(source.replace('dot(sub(p,pivot),outward)','dot(sub(p,pivot),axis)'))), /Expected/);

function validateSparseLip(measure) {
    const {glb,decode} = fixture(1,.16);
    const target = 22 * .0254 / 2 * (21 / 19);
    const smoothFraction = (.22-.16)/((.37055-.16)*.35);
    const blend = 1-smoothFraction*smoothFraction*(3-2*smoothFraction);
    const visible = desired => .22 * (1 + blend * (desired/.16-1));
    // The 16 smaller points are below the 12th percentile. During both
    // correction passes the visible band is the translated 220 mm ring.
    close(measure(glb,decode).radii[2], visible(target*target/visible(target)) * .99);
}

validateSparseLip(profile);
assert.throws(() => validateSparseLip(loadTyres(source.replace('return measure(target * target / first.bore)','return first'))), /Expected/);
function validateFacePercentile(measure) {
    const {glb,decode} = fixture(1,.04,.32);
    close(measure(glb,decode).radii[2],22 * .0254 / 2 * (21 / 19));
}
validateFacePercentile(profile);
assert.throws(() => validateFacePercentile(loadTyres(source.replace('Math.floor(band.length*.12)','0'))), /Expected/);

const assetDir = process.argv[2];
if (assetDir) {
    const fogModule = repoRequire('./NativeSceneFogAssets.cjs');
    const draco = await fogModule.loadDecoder();
    for (const trim of ['hev','gt']) {
        const file = path.join(assetDir,'haval-h6-' + trim + '-lite.glb');
        assert.ok(existsSync(file), 'Expected local lite GLB for ' + trim);
        const glb = fogModule.readGlb(file);
        const cached = new Map();
        function decode(primitive) {
            if (!cached.has(primitive)) cached.set(primitive,fogModule.decodePrimitive(draco,glb,primitive));
            return cached.get(primitive);
        }
        const actual = profile(glb,decode);
        assert.ok(Math.abs(actual.caliper) < .25);
        for (const key of ['radii','outerFaces','halfSpans']) {
            assert.equal(actual[key].length,4);
            assert.ok(actual[key].every(Number.isFinite));
        }
        const step = actual.radii[1] - actual.radii[0];
        assert.ok(step > 0);
        close(step,actual.radii[3]-actual.radii[2]);
        assert.ok(actual.radii.every(radius => radius > .2 && radius < .4));
        assert.ok(actual.outerFaces.every(face => face > actual.caliper && face < .25));
        assert.ok(actual.halfSpans.every(span => span > .05 && span < .25));
        const resized = profile(glb,decode,.9);
        close(actual.radii[2],resized.radii[2]);
        const faceChangeMm = Math.max(...actual.outerFaces.map((x,i) => Math.abs(x-resized.outerFaces[i]) * 1000));
        const halfSpanChangeMm = Math.max(...actual.halfSpans.map((x,i) => Math.abs(x-resized.halfSpans[i]) * 1000));
        console.log(trim + ' fit verified. Largest 0.9× change: face ' + faceChangeMm.toFixed(3)
            + ' mm, half-span ' + halfSpanChangeMm.toFixed(3) + ' mm.');
    }
}
console.log('Tyre fit checks passed.');
