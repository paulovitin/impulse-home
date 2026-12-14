import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createRequire} from 'node:module';
import vm from 'node:vm';
import {test} from 'node:test';

const require = createRequire(import.meta.url);
const source = readFileSync(new URL('./NativeSceneTyreAssets.cjs', import.meta.url), 'utf8');
function loadTyres(code = source) {
    const module = {exports: {}};
    vm.compileFunction(code, ['module', 'require'])(module, require);
    return module.exports;
}
const tyre = loadTyres();

function close(actual, expected, message, tolerance = 2e-6) {
    assert.ok(Math.abs(actual - expected) < tolerance, `${message}: ${actual} vs ${expected}`);
}

const tread = .37055;
const bore = .16;
const faceRing = .22;
const secondBore = .19;
const angle = Math.PI / 6;
const rotation = [0, Math.sin(angle / 2), 0, Math.cos(angle / 2)];

function ring(xyz, r, z, count) {
    for (let i = 0; i < count; i++) {
        const theta = 2 * Math.PI * i / count;
        xyz.push(Math.fround(r * Math.cos(theta)), Math.fround(r * Math.sin(theta)), Math.fround(z));
    }
}

function fixture() {
    const primary = [], secondary = [];
    for (const z of [-.1, .1]) {
        ring(primary, faceRing, z, 144);
        ring(primary, tread, z, 144);
        ring(primary, bore, z, 16);
    }
    for (const z of [-.06, .06]) {
        ring(secondary, secondBore, z, 144);
        ring(secondary, tread, z, 144);
    }
    const xyzFor = [primary, secondary, [0, 0, .04, .01, .02, -.03, -.01, .01, .02]];
    const nodes = [];
    for (const x of [-1.369, 1.369]) for (const z of [.8, -.8]) {
        nodes.push({name: 'Tyre', mesh: 0, translation: [x, 0, z], rotation});
        nodes.push({name: 'BrakeDisks', mesh: 1, translation: [x, 0, z], rotation});
    }
    const primitives = [0, 1].map(i => ({attributes: {POSITION: i}, material: 0}));
    const glb = {json: {nodes, scenes: [{nodes: nodes.map((_, i) => i)}],
        meshes: [{primitives}, {primitives: [{attributes: {POSITION: 2}, material: 1}]}],
        materials: [{name: 'Tire Top'}, {name: 'Break'}]}};
    const decode = primitive => ({xyz: xyzFor[primitive.attributes.POSITION]});
    return {glb, decode, primary, secondary};
}

function localRadialGain(radius, opening, target) {
    const fraction = Math.max(0, Math.min(1, (radius - opening) / ((tread - opening) * .35)));
    const smooth = fraction * fraction * (3 - 2 * fraction);
    return (target / opening - 1) * (1 - smooth);
}

function faceAt(target) {
    // The secondary primitive is inboard. The narrow lip contributes 16 of
    // 304 front-face vertices, so the 12th percentile picks the first dense ring.
    const radial = faceRing * (1 + localRadialGain(faceRing, bore, target));
    return Math.min(tread, radial);
}

function corrected(target) {
    const found = faceAt(target);
    return Math.abs(found - target) > .01 * target ? target * target / found : target;
}

function expectedRadii() {
    const cap = inches => {
        const target = inches * .0254 / 2 * 21 / 19;
        return Math.min(target, .99 * faceAt(corrected(target)));
    };
    const lo = cap(19), hi = cap(22), step = (hi - lo) / 3;
    return [lo + step, lo + 2 * step, hi, hi + step];
}

function verifyInterpolation(bake, fitScale = 1) {
    const {glb, decode, primary, secondary} = fixture();
    const before = primary.slice();
    const result = bake(glb, decode, fitScale);
    const {profile, targets, fractions} = result;
    assert.deepEqual(Object.keys(result).sort(), ['fractions', 'profile', 'targets']);
    assert.equal(targets.length, 1, 'Four uses of the tyre mesh share one set of deltas');
    assert.equal(targets[0].meshIndex, 0);
    assert.equal(targets[0].primitives.length, 2);
    assert.equal(fractions.length, 4);
    assert.equal(Math.min(...fractions), 0);
    assert.equal(Math.max(...fractions), 1);
    assert.deepEqual(primary, before);
    const radii = expectedRadii();
    const expectedTargets = radii.map(radius => corrected(radius * fitScale * .965));
    close(profile.caliper, .04, 'Brake extent follows the tilted axle');
    for (const [primitiveIndex, base] of [primary, secondary].entries()) {
        const localBore = primitiveIndex ? secondBore : bore;
        const [low, high] = targets[0].primitives[primitiveIndex];
        assert.ok(low instanceof Float32Array && high instanceof Float32Array);
        assert.equal(low.length, base.length);
        assert.equal(high.length, base.length);
        for (let size = 0; size < 4; size++) {
            close(profile.radii[size], radii[size], 'Catalog radius with bore cap and size step');
            close(profile.outerFaces[size], .1, 'Outward face stays aligned');
            close(profile.halfSpans[size], .1, 'Axial half-span stays aligned');
            const t = fractions[size];
            for (let i = 0; i < base.length; i += 3) {
                const radius = Math.hypot(base[i], base[i + 1]);
                const gain = localRadialGain(radius, localBore, expectedTargets[size]);
                for (let axis = 0; axis < 2; axis++) {
                    const p = base[i + axis] + low[i + axis] * (1 - t) + high[i + axis] * t;
                    close(p, base[i + axis] * (1 + gain), 'Local morph POSITION');
                }
                close(low[i + 2] * (1 - t) + high[i + 2] * t, 0, 'No movement along the local axle');
            }
        }
    }
    assert.deepEqual(profile, tyre.tyreProfile(glb, decode, fitScale));
}

test('two mesh-wide endpoint weights recover both bores and preserve the stock fit profile', () => {
    verifyInterpolation(tyre.tyreMorphs);
    verifyInterpolation(tyre.tyreMorphs, .88);
});

test('reuses the first geometry for equivalent definitions and fits a distinct rear tyre', () => {
    const {glb, decode, primary, secondary} = fixture();
    const rear = [];
    for (const z of [-.1, .1]) {
        ring(rear, .20, z, 144);
        ring(rear, tread, z, 144);
    }
    glb.json.accessors = [
        {min: [-tread, -tread, -.1], max: [tread, tread, .1]},
        {min: [-tread, -tread, -.06], max: [tread, tread, .06]},
        {min: [-.01, 0, -.03], max: [.01, .02, .04]},
        {min: [-tread, -tread, -.1], max: [tread, tread, .1]}
    ];
    const aliases = glb.json.meshes[0].primitives.map(p => ({...p, attributes: {...p.attributes}}));
    const rearPrimitive = {attributes: {POSITION: 3}, material: 0};
    glb.json.meshes.push({primitives: aliases}, {primitives: [rearPrimitive]});
    glb.json.nodes[2].mesh = 2;
    glb.json.nodes[4].mesh = 3;
    const {targets} = tyre.tyreMorphs(glb, primitive => {
        assert.ok(!aliases.includes(primitive), 'An equivalent buffer is already cached from the front-left tyre');
        return primitive === rearPrimitive ? {xyz: rear} : decode(primitive);
    });
    assert.deepEqual(targets.map(entry => entry.meshIndex), [0, 2, 3]);
    assert.deepEqual(targets[0].primitives, targets[1].primitives);
    const [rearLow, rearHigh] = targets[2].primitives[0];
    assert.equal(rearLow.length, rear.length);
    assert.ok(rearHigh[0] > rearLow[0]);
    assert.equal(targets[0].primitives[0][0].length, primary.length);
    assert.equal(targets[0].primitives[1][0].length, secondary.length);
});

test('regression controls catch missing bore correction and interpolation in nominal steps', () => {
    const withoutCorrection = loadTyres(source.replace('return measure(target * target / first.bore);', 'return first;'));
    assert.throws(() => verifyInterpolation(withoutCorrection.tyreMorphs), /Catalog radius|Local morph POSITION/);
    const nominalWeights = loadTyres(source.replace('correctedTargets.map(value => (value-low)/(high-low))', '[0, 1/3, 2/3, 1]'));
    assert.throws(() => verifyInterpolation(nominalWeights.tyreMorphs), /Local morph POSITION/);
});
