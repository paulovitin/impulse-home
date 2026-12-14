import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {compactBody,read,write} from './NativeSceneCompact.cjs';
import {wheelsIfSupported} from './NativeSceneWheelPrefix.cjs';
import {execFileSync} from 'node:child_process';
import {existsSync,mkdirSync,mkdtempSync,rmSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';

// An embedded index view shared by the brake and body. The unused range at
// the start goes away during compaction. Donor indices must follow the remap.
const json = {
    asset:{version:'2.0'},scene:0,scenes:[{nodes:[]}],nodes:[],
    buffers:[{byteLength:72}],
    bufferViews:[
        {buffer:0,byteLength:20,target:34963},
        {buffer:0,byteOffset:20,byteLength:36,target:34962},
        {buffer:0,byteOffset:56,byteLength:8},
        {buffer:0,byteOffset:64,byteLength:8}
    ],
    images:[{bufferView:2},{bufferView:3,mimeType:'image/ktx2'}],
    samplers:[{}, {magFilter:9729}],
    textures:[{}, {sampler:1,extensions:{KHR_texture_basisu:{source:1}}}],
    accessors:[
        ...[0,8,14].map(byteOffset => ({bufferView:0,byteOffset,type:'SCALAR',count:3,componentType:5123})),
        {bufferView:1,type:'VEC3',componentType:5126,count:3}
    ],
    materials:['Body','Tire Top','Break','Tire Side'].map(name => ({
        name,pbrMetallicRoughness:name === 'Break' ? {baseColorTexture:{index:1}} : {roughnessFactor:0.3},
        extensions:{KHR_materials_clearcoat:{clearcoatFactor:1}}
    })),
    meshes:[0,1,2,3].map(material => ({
        primitives:[{attributes:{POSITION:3},indices:material ? 1 : 2,material}]
    }))
};
const node = n => json.nodes.push(n)-1;
for (const x of [-1,1]) for (const z of [-1,1]) {
    const children = [node({name:'Break_Disks',mesh:2}),node({name:'Body',mesh:0})];
    for (const mesh of [1,3]) children.push(node({
        name:mesh === 1 ? 'hub_lb' : 'hub_lb_1',mesh,
        children:['Base','19','20','21','22'].map(k => node({name:'ImpulseTyre'+k,mesh}))
    }));
    json.scenes[0].nodes.push(node({name:'Axle',translation:[x,0,z],scale:[1,1,z],children}));
}
const bin = Buffer.from(Array.from({length:72},(_,i) => i));
const generate = doc => compactBody(write(doc,[bin]));
const source = generate(json);
const {body,recipe} = wheelsIfSupported(source);
assert.deepEqual(wheelsIfSupported(source),{body,recipe});
assert.equal(wheelsIfSupported(null),null);
const before = read(source), after = read(body);
const view = ({json,data},i) => {
    const v = json.bufferViews[i];
    return data.subarray(v.byteOffset,v.byteOffset+v.byteLength);
};
for (const [i,v] of before.json.bufferViews.entries()) {
    assert.deepEqual(view(before,i),view(after,i));
    v.byteOffset = after.json.bufferViews[i].byteOffset;
}
assert.deepEqual(before.json,after.json);
assert.equal(recipe.toString('ascii',0,4),'WHL1');
const skip = recipe.readUInt32BE(4), size = recipe.readUInt32BE(8);
assert.equal(recipe.readUInt32BE(12),recipe.length-48);
assert.equal(skip,body.length-after.data.length);
assert(size < after.data.length);
const subset = Buffer.concat([recipe.subarray(48),body.subarray(skip,skip+size)]);
assert.deepEqual(createHash('sha256').update(subset).digest(),recipe.subarray(16,48));
const rebuilt = read(subset), d = rebuilt.json;
assert.equal(d.nodes.filter(n => n.mesh !== undefined).length,52);
assert.equal(d.nodes.filter(n => n.name === 'Body').length,0);
assert.deepEqual(d.scenes[0].nodes.map(i => d.nodes[i].scale[2]),[-1,1,-1,1]);
assert.deepEqual(view(rebuilt,d.images[0].bufferView),bin.subarray(64));
assert.equal(d.textures[0].extensions.KHR_texture_basisu.source,0);
assert.equal(d.samplers[d.textures[0].sampler].magFilter,9729);
for (const mesh of d.meshes) {
    const p = mesh.primitives[0], mat = d.materials[p.material];
    assert.deepEqual(view(rebuilt,d.accessors[p.indices].bufferView),bin.subarray(8,14));
    assert.deepEqual(view(rebuilt,d.accessors[p.attributes.POSITION].bufferView),bin.subarray(20,56));
    if (mat.name === 'Break') assert.equal(mat.pbrMetallicRoughness.baseColorTexture.index,0);
    else {
        assert.deepEqual(mat,json.materials.find(m => m.name === mat.name));
    }
}
function reject(mutate,expected) {
    const doc = structuredClone(json);
    mutate(doc);
    const warnings = [];
    const compact = generate(doc);
    const before = Buffer.from(compact);
    assert.equal(wheelsIfSupported(compact, message => warnings.push(message)),null);
    assert.deepEqual(compact,before);
    assert.equal(warnings.length,1);
    assert.match(warnings[0],expected);
}
reject(j => j.scenes[0].nodes.pop(),/Incomplete HEV wheels/);
reject(j => j.nodes.find(n => n.name === 'hub_lb').children.pop(),/Incomplete tyre rings/);
reject(j => j.meshes[1].primitives[0].material = 3,/Unexpected donor material/);
reject(j => j.images[1].uri = 'texture',/Invalid brake image/);
reject(j => j.nodes[0].skin = 0,/Unsupported wheel node/);
reject(j => j.scenes[0].nodes.push(j.scenes[0].nodes[0]),/Repeated HEV node/);
// Rebuilding without private assets must remove an earlier recipe.
const scratch = mkdtempSync(join(tmpdir(),'wheel-prefix-'));
try {
    const wheels = join(scratch,'scene-wheels'), recipe = join(wheels,'hev.whl');
    mkdirSync(wheels);
    writeFileSync(recipe,'stale');
    execFileSync(process.execPath,[
        fileURLToPath(new URL('./NativeSceneFogAssets.cjs',import.meta.url)),
        ...['missing','fog','wind','ground','scene-wheels','bodies'].map(name => join(scratch,name))
    ]);
    assert(!existsSync(recipe));
} finally {
    rmSync(scratch,{recursive:true,force:true});
}
console.log('HEV wheel prefix OK');
