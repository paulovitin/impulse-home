import assert from 'node:assert/strict';
import { compareBodies } from './check-native-body-equivalence.mjs';

// Two identical positions in separate views become one packed accessor.
// The compressed primitive and image stand in for opaque binary payloads.
function fixture(packed, edit = () => {}) {
    const data = Buffer.alloc(packed ? 44 : 72);
    for (let i = 0; i < 6; i++) {
        data.writeFloatLE(i, i * 4 + (!packed && i >= 3 ? 4 : 0));
        if (!packed) data.writeFloatLE(i, 28 + i * 4);
    }
    const offset = packed ? 24 : 52;
    data.set([0,1,0,0, 4,5,6,7, 8,9,10,11], offset);
    data.writeFloatLE(1, offset + 16);
    const position = {type:'VEC3', count:2, componentType:5126, bufferView:0};
    const index = {type:'SCALAR', count:3, componentType:5121, bufferView:1};
    const time = {type:'SCALAR', count:2, componentType:5126, bufferView:4};
    const json = {
        asset:{version:'2.0'}, buffers:[{byteLength:data.length}],
        bufferViews:[
            {buffer:0, byteLength:packed ? 24 : 28, byteStride:packed ? 12 : 16},
            ...[0,4,8].map(n => ({buffer:0, byteOffset:offset+n, byteLength:4})),
            {buffer:0, byteOffset:offset+12, byteLength:8},
            ...packed ? [] : [{buffer:0, byteOffset:28, byteLength:24}]
        ],
        accessors:packed ? [index, position, time] : [position, index, {...position, bufferView:5}, time],
        images:[{bufferView:2, mimeType:'image/ktx2'}],
        samplers:[{wrapS:10497}], textures:[{extensions:{KHR_texture_basisu:{source:0}}}],
        materials:[{normalTexture:{index:0}}],
        meshes:[{primitives:[
            {attributes:{POSITION:packed ? 1 : 0}, indices:packed ? 0 : 1, material:0},
            {attributes:{POSITION:packed ? 1 : 2}, extensions:{
                KHR_draco_mesh_compression:{bufferView:3, attributes:{POSITION:0}}}}
        ]}],
        nodes:[{mesh:0,children:[1]}, {name:'child'}],
        scenes:[{nodes:[0]}], scene:0,
        animations:[{samplers:[{input:packed ? 2 : 3, output:packed ? 1 : 2}],
            channels:[{sampler:0,target:{node:1,path:'translation'}}]}]
    };
    edit(json, data, offset);
    const text = Buffer.from(JSON.stringify(json));
    const length = Math.ceil(text.length / 4) * 4;
    const glb = Buffer.alloc(28 + length + data.length, 32);
    [0x46546c67, 2, glb.length, length, 0x4e4f534a].forEach((n,i) => glb.writeUInt32LE(n, i*4));
    text.copy(glb, 20);
    glb.writeUInt32LE(data.length, 20 + length);
    glb.writeUInt32LE(0x004e4942, 24 + length);
    data.copy(glb, 28 + length);
    return glb;
}

const original = fixture(false);
assert.equal(compareBodies(original, fixture(true)).ok, true);
assert.equal(compareBodies(original, fixture(false, (_, data) => data[12]++)).ok, true);
for (const [part, edit] of [
    ['accessors', (_, data) => data[16]++],
    ['accessors', (_, data, offset) => data[offset]++],
    ['images', (_, data, offset) => data[offset+4]++],
    ['meshes', (_, data, offset) => data[offset+8]++],
    ['meshes', j => j.meshes[0].primitives.reverse()],
    ['materials', j => j.materials[0].doubleSided = true],
    ['textures', j => j.textures[0].sampler = 0],
    ['nodes', j => j.nodes[0].children = []],
    ['nodes', j => j.nodes[1].scale = [2,2,2]],
    ['animations', (_, data, offset) => data[offset+16]++],
    ['animations', j => j.animations[0].channels[0].target.node = 0],
    ['animations', j => j.animations[0].samplers[0].interpolation = 'STEP']
]) {
    const result = compareBodies(original, fixture(false, edit));
    assert.equal(result.ok, false);
    assert.ok(result.changed.includes(part), part);
}
assert.throws(() => compareBodies(original, fixture(false, j => j.bufferViews[0].byteStride = 32)));
assert.throws(() => compareBodies(original, original.subarray(0, -1)));

// The unused accessor has unique metadata. Removing it is safe only while
// nothing references it, even when a binding lives outside a mesh.
function extra(bind = () => {}, name = 'unused') {
    return fixture(false, j => {
        const id = j.accessors.push({...j.accessors[0], name}) - 1;
        bind(j, id);
    });
}
const pruned = compareBodies(extra(), original);
assert.equal(pruned.ok, true);
assert.deepEqual(pruned.unusedAccessors, [1, 0]);
assert.equal(compareBodies(extra(), extra(undefined, 'changed')).ok, false);
for (const bind of [
    (j, id) => j.meshes[0].primitives[0].targets = [{POSITION:id}],
    (j, id) => j.animations[0].samplers[0].output = id,
    (j, id) => j.skins = [{joints:[0], inverseBindMatrices:id}],
    (j, id) => j.nodes[1].extensions = {EXT_mesh_gpu_instancing:{attributes:{SCALE:id}}}
]) {
    const edited = compareBodies(extra(bind), extra(bind, 'changed'));
    assert.deepEqual(edited.unusedAccessors, [0, 0]);
    assert.ok(edited.changed.includes('accessors'));
}
assert.throws(() => compareBodies(extra(), extra((j, id) => {
    j.extensions = {UNKNOWN:{index:id}};
})), /unsupported extension/);
assert.throws(() => compareBodies(extra(), fixture(false, j => {
    j.meshes[0].primitives[0].attributes.POSITION = j.accessors.length;
})), /invalid reference/);
