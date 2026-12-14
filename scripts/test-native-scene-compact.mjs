import assert from 'node:assert/strict';
import {compactBody,compactIfSupported} from './NativeSceneCompact.cjs';

const draco = 'KHR_draco_mesh_compression';
const xyz = {componentType:5126,count:3,type:'VEC3'};
const index = {componentType:5123,count:3,type:'SCALAR',bufferView:4};
const json = {
    asset:{version:'2.0'}, buffers:[{byteLength:112}],
    bufferViews:[
        {buffer:0,byteLength:4},
        {buffer:0,byteOffset:4,byteLength:3},
        {buffer:0,byteOffset:8,byteLength:36,target:34962},
        {buffer:0,byteOffset:44,byteLength:36,target:34962},
        {buffer:0,byteOffset:80,byteLength:32,target:34963}
    ],
    accessors:[
        {...index}, {...xyz,bufferView:2}, {...xyz,bufferView:3},
        {...index,byteOffset:6}, {...index,byteOffset:12},
        {...index,byteOffset:20,componentType:5125}, xyz
    ],
    nodes:[{mesh:0,name:'Pivot',translation:[1,2,3]}],
    meshes:[{primitives:[
        {attributes:{POSITION:1},indices:3,targets:[{POSITION:2}]},
        {attributes:{POSITION:2},indices:4},
        {attributes:{POSITION:1},indices:5},
        {attributes:{POSITION:6},extensions:{[draco]:{bufferView:1,attributes:{POSITION:9}}}}
    ]}],
    extensionsUsed:[draco], images:[{bufferView:1,mimeType:'image/png'}]
};
function encode(doc) {
    const text = Buffer.from(JSON.stringify(doc));
    const n = Math.ceil(text.length/4)*4;
    const bytes = Buffer.alloc(28+n+112,32);
    [0x46546c67,2,bytes.length,n,0x4e4f534a].forEach((v,i) => bytes.writeUInt32LE(v,i*4));
    text.copy(bytes,20);
    bytes.writeUInt32LE(112,20+n);
    bytes.writeUInt32LE(0x004e4942,24+n);
    const data = bytes.subarray(28+n);
    data.set([1,2,3],4);
    for (const start of [86,92]) data.set([0,0,1,0,2,0],start);
    data.set([2,0,0,0,1,0,0,0,0,0,0,0],100);
    return bytes;
}
function unpack(bytes) {
    const n = bytes.readUInt32LE(12);
    assert.equal(bytes.length,bytes.readUInt32LE(8));
    assert.equal(bytes.length,28+n+bytes.readUInt32LE(20+n));
    return {doc:JSON.parse(bytes.toString('utf8',20,20+n)),data:bytes.subarray(28+n)};
}

const source = encode(json);
const copy = Buffer.from(source);
const result = compactBody(source);
assert.deepEqual(compactIfSupported(source,'supported',assert.fail),result);
const external = structuredClone(json);
external.materials = [{extensions:{KHR_materials_unlit:{}}}];
external.extensionsUsed.push('KHR_materials_unlit');
const untouched = encode(external);
const warnings = [];
assert.equal(compactIfSupported(untouched,'local.glb',s => warnings.push(s)),untouched);
assert.deepEqual(untouched,encode(external));
assert.equal(warnings.length,1);
assert.match(warnings[0],/local\.glb.*KHR_materials_unlit/);
assert.throws(() => compactIfSupported(source.subarray(0,-1),'broken',assert.fail),/Invalid GLB header/);
assert.deepEqual(source,copy);
assert.deepEqual(compactBody(result),result);
const {doc,data} = unpack(result);
assert.deepEqual(doc.nodes,json.nodes);
assert.equal(doc.images[0].bufferView,0);
assert.deepEqual(doc.bufferViews.map(v => [v.byteOffset,v.byteLength]),[[0,3],[4,36],[40,20]]);
assert.equal(data.length,60);
assert.deepEqual([...data.subarray(0,4)],[1,2,3,0]);
assert.deepEqual([...data.subarray(40)],[0,0,1,0,2,0,0,0,2,0,0,0,1,0,0,0,0,0,0,0]);
assert.deepEqual(doc.accessors.map(a => a.bufferView),[1,1,2,2,2,undefined]);
assert.deepEqual(doc.accessors.slice(2,5).map(a => a.byteOffset),[0,0,8]);
const primitives = doc.meshes[0].primitives;
assert.deepEqual(primitives[0],{attributes:{POSITION:0},indices:2,targets:[{POSITION:1}]});
assert.deepEqual(primitives[3].extensions[draco],{bufferView:0,attributes:{POSITION:9}});

// Identical bytes with different layout metadata must stay separate.
const variant = structuredClone(json);
variant.bufferViews[3].byteStride = 12;
assert.equal(unpack(compactBody(encode(variant))).doc.bufferViews.length,4);

function rejects(change, expected) {
    const input = structuredClone(json);
    change(input);
    const bytes = encode(input);
    assert.throws(() => compactBody(bytes),expected);
    assert.deepEqual(bytes,encode(input));
}
rejects(j => j.extensionsUsed.push('KHR_materials_future'),/Unsupported GLB extension/);
rejects(j => j.extensionsRequired = ['EXT_unknown'],/Unsupported GLB extension/);
rejects(j => j.nodes[0].extensions = {EXT_unknown:{bufferView:0}},/Unsupported GLB extension/);
rejects(j => j.accessors[1].sparse = {},/sparse/);
rejects(j => j.accessors[3].byteOffset = 29,/Invalid index range/);
rejects(j => j.images[0].bufferView = 99,/Invalid buffer view reference/);
rejects(j => j.meshes[0].primitives[0].indices = 99,/Invalid accessor reference/);
assert.throws(() => compactBody(source.subarray(0,-1)),/Invalid GLB header/);

// Animation-only accessors survive even when no primitive uses their view.
const animated = structuredClone(json);
animated.accessors.push({bufferView:0,componentType:5126,count:1,type:'SCALAR'},
    {bufferView:2,componentType:5126,count:1,type:'VEC3'});
animated.animations = [{samplers:[{input:7,output:8}],
    channels:[{sampler:0,target:{node:0,path:'translation'}}]}];
const scene = unpack(compactBody(encode(animated))).doc;
assert.deepEqual(scene.animations[0].samplers,[{input:6,output:7}]);
assert.deepEqual(scene.animations[0].channels,animated.animations[0].channels);
assert.equal(scene.accessors[6].bufferView,0);
