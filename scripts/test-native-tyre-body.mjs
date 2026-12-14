import assert from 'node:assert/strict';
import {encodeTyreBody} from './NativeSceneTyreBody.cjs';
import {compactIfSupported} from './NativeSceneCompact.cjs';

// Two tyre nodes share a mesh. Keep their transforms independent and share
// one table of sizes. One triangle moves and the other stays on the tread.
const xyz = [0,0,0, 1,0,0, 1,1,0, 0,1,0];
const normals = [0,0,1, 0,0,1, 0,0,1, 0,0,1];
const indices = [0,1,2, 0,2,3];
const decode = () => ({xyz,normals,indices});
const glb = {
    json: {
        asset:{version:'2.0'}, nodes:[{mesh:0,children:[2]},{mesh:0},{mesh:1}],
        meshes:[{extras:{label:'tyre'},primitives:[{attributes:{POSITION:0,NORMAL:1},material:1,indices:2}]},
                {primitives:[{attributes:{POSITION:0}}]}],
        accessors:[{bufferView:0,componentType:5126,count:4,type:'VEC3'},
            {bufferView:1,componentType:5126,count:4,type:'VEC3'},
            {bufferView:2,componentType:5123,count:6,type:'SCALAR'}],
        bufferViews:[{buffer:0,byteLength:48},{buffer:0,byteOffset:48,byteLength:48},
            {buffer:0,byteOffset:96,byteLength:12}],buffers:[{byteLength:108}],
        extras:{paint:'unchanged'}
    },
    data:Buffer.alloc(108)
};
[...xyz,...normals].forEach((v,i)=>glb.data.writeFloatLE(v,i*4));
indices.forEach((v,i)=>glb.data.writeUInt16LE(v,96+i*2));
const low = new Float32Array(12), high = new Float32Array(12);
low[5] = -.125;
high[5] = .25;
const input = {fractions:[0,.34,.71,1], targets:[{meshIndex:0,primitives:[[low,high]]}]};
for (const compressed of [false,true]) {
    const source = structuredClone(glb.json);
    const primitive = source.meshes[0].primitives[0];
    if (compressed) primitive.extensions = {KHR_draco_mesh_compression:{bufferView:0}};
    const bytes = encodeTyreBody({json:source,data:glb.data},input,decode);
    const compact = compactIfSupported(bytes,'fixture.glb',assert.fail);
    assert(compact.length < bytes.length);
    assert.deepEqual(compactIfSupported(compact,'fixture.glb',assert.fail),compact);
    const packed = JSON.parse(compact.toString('utf8',20,20+compact.readUInt32LE(12)));
    assert.deepEqual(packed.nodes,JSON.parse(bytes.toString('utf8',20,20+bytes.readUInt32LE(12))).nodes);
    assert.equal(packed.meshes.length,source.meshes.length+5);
    assert.equal(bytes.readUInt32LE(0),0x46546c67);
    assert.equal(bytes.readUInt32LE(4),2);
    assert.equal(bytes.readUInt32LE(8),bytes.length);
    const header = bytes.readUInt32LE(12);
    assert.equal(header%4,0);
    assert.equal(bytes.readUInt32LE(16),0x4e4f534a);
    const json = JSON.parse(bytes.toString('utf8',20,20+header));
    const data = bytes.subarray(28+header);
    assert.equal(bytes.readUInt32LE(20+header),data.length);
    assert.equal(bytes.readUInt32LE(24+header),0x004e4942);
    assert.equal(json.buffers[0].byteLength,data.length);
    assert.deepEqual(data.subarray(0,glb.data.length),glb.data);
    assert.deepEqual(json.extras,glb.json.extras);
    assert.equal(source.accessors.length,3);
    assert.equal(source.meshes.length,2);
    assert.deepEqual(json.meshes[1],glb.json.meshes[1]);
    assert.equal(json.nodes[0].children[0],2);
    const original = json.meshes[0].primitives[0];
    assert.equal(original.extensions,undefined);
    assert.equal(original.attributes.POSITION===0,!compressed);
    function values(id) {
        const a = json.accessors[id], view = json.bufferViews[a.bufferView];
        const size = a.componentType===5123 ? 2 : 4;
        assert.equal(view.byteOffset%4,0);
        assert.equal(view.byteLength,a.count*size*(a.type==='SCALAR'?1:3));
        return Array.from({length:view.byteLength/size},(_,k)=>{
            const pos = view.byteOffset+size*k;
            return size===2 ? data.readUInt16LE(pos) : data.readFloatLE(pos);
        });
    }
    assert.deepEqual(values(original.indices),[0,2,3]);
    const rings = json.nodes[1].children.map(id=>json.nodes[id]);
    assert.equal(rings.length,5);
    assert.deepEqual(rings.map(r=>r.name),['Base',19,20,21,22].map(d=>'ImpulseTyre'+d));
    assert.deepEqual(rings.map(r=>r.mesh),json.nodes[0].children.slice(1).map(id=>json.nodes[id].mesh));
    assert.equal(new Set(json.nodes.slice(0,2).flatMap(n=>n.children)).size,11);
    for (const [k,ring] of rings.entries()) {
        const piece = json.meshes[ring.mesh].primitives[0];
        assert.equal(piece.material,primitive.material);
        const positions = values(piece.attributes.POSITION);
        const target = k===0 ? 0 : low[5]+input.fractions[k-1]*(high[5]-low[5]);
        assert(Math.abs(positions[5]-target)<1e-6);
        assert.deepEqual(values(piece.indices),[0,1,2]);
        assert.equal(values(piece.attributes.NORMAL).length,9);
    }
}
for (const corrupt of [
    (g,s)=>s.targets.push(s.targets[0]),
    (g,s)=>s.fractions[1]=NaN,
    (g,s)=>s.targets[0].primitives[0].pop(),
    (g,s)=>s.targets[0].primitives[0][1][2]=Infinity,
    g=>g.json.accessors[0].count++,
    g=>g.json.nodes[0].weights=[1],
    g=>g.json.buffers[0].byteLength++
]) {
    const g = {data:glb.data,json:structuredClone(glb.json)}, spec = structuredClone(input);
    corrupt(g,spec);
    assert.throws(()=>encodeTyreBody(g,spec,decode));
}
console.log('Tyre GLB layout, index partition and malformed input checks passed.');
