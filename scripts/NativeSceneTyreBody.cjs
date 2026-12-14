// Bake tyre sizes into small sets of triangles. The unaltered tread remains
// on its original node. Filament draws one ring per tyre part at a time.
const {splitTyre} = require('./NativeSceneTyreBands.cjs');
const RINGS = ['Base','19','20','21','22'];

function writer(json, data) {
    const chunks = [data];
    const accessors = [];
    let size = data.length;
    function add(values, attribute) {
        const scalar = attribute === 'indices';
        const type = scalar ? 'SCALAR' : 'VEC3';
        const componentType = !scalar ? 5126 : values instanceof Uint32Array ? 5125 : 5123;
        const count = scalar ? values.length : values.length/3;
        if (!Number.isSafeInteger(count) || !count) throw new Error('Invalid tyre array');
        const bytes = componentType === 5123 ? 2 : 4;
        const chunk = Buffer.allocUnsafe(values.length*bytes);
        const min = [Infinity,Infinity,Infinity], max = [-Infinity,-Infinity,-Infinity];
        for (let i = 0; i < values.length; i++) {
            const value = values[i], axis = i%3;
            if (!Number.isFinite(value)) throw new Error('Invalid tyre value');
            if (scalar) {
                chunk.writeUIntLE(value,bytes*i,bytes);
            } else {
                min[axis] = Math.min(min[axis],value);
                max[axis] = Math.max(max[axis],value);
                chunk.writeFloatLE(value || 0,4*i);
            }
        }
        // Several GT parts have identical buffers even though their materials differ.
        const cached = accessors.find(a => a.attribute === attribute && a.componentType === componentType
                && a.chunk.equals(chunk));
        if (cached) return cached.index;
        const bufferView = json.bufferViews.length;
        json.bufferViews.push({buffer:0, byteOffset:size, byteLength:chunk.length, target:scalar ? 34963 : 34962});
        chunks.push(chunk);
        const padding = (4 - chunk.length%4)%4;
        if (padding) chunks.push(Buffer.alloc(padding));
        size += chunk.length + padding;
        const index = json.accessors.push({bufferView,componentType,type,count,
            ...(attribute === 'POSITION' ? {min,max} : {})}) - 1;
        accessors.push({attribute,componentType,chunk,index});
        return index;
    }
    function finish() {
        json.buffers[0].byteLength = size;
        const utf8 = Buffer.from(JSON.stringify(json));
        const padded = (utf8.length+3)&~3;
        const out = Buffer.alloc(28+padded,0x20);
        out.writeUInt32LE(0x46546c67,0);
        out.writeUInt32LE(2,4);
        out.writeUInt32LE(out.length+size,8);
        out.writeUInt32LE(padded,12);
        out.writeUInt32LE(0x4e4f534a,16);
        utf8.copy(out,20);
        out.writeUInt32LE(size,20+padded);
        out.writeUInt32LE(0x004e4942,24+padded);
        return Buffer.concat([out,...chunks]);
    }
    return {add,finish};
}

function encodeTyreBody(glb, {targets,fractions}, decode) {
    const {json:source,data} = glb;
    if (source.buffers?.length !== 1 || source.buffers[0].uri
            || data.length < source.buffers[0].byteLength || data.length % 4 !== 0) {
        throw new Error('Expected an aligned embedded GLB body');
    }
    if (!targets.length || fractions.length !== 4 || fractions.some(w => !Number.isFinite(w) || w < 0 || w > 1)) {
        throw new Error('Missing tyre sizes');
    }
    const json = structuredClone(source);
    const {add,finish} = writer(json,data);
    const processed = new Set();
    for (const {meshIndex,primitives} of targets) {
        const mesh = json.meshes[meshIndex];
        if (!mesh || mesh.weights?.length || primitives.length !== mesh.primitives.length
                || processed.has(meshIndex)) throw new Error('Unexpected tyre mesh layout');
        processed.add(meshIndex);
        const rings = RINGS.map(() => ({primitives:[]}));
        const tread = [];
        for (const [i,p] of mesh.primitives.entries()) {
            const original = source.meshes[meshIndex].primitives[i];
            const count = source.accessors[original.attributes.POSITION].count;
            if (p.targets?.length || (p.mode ?? 4) !== 4 || p.attributes.NORMAL === undefined
                    || Object.keys(p.attributes).length !== 2) throw new Error('Unexpected tyre attributes');
            const inputs = decode(original);
            if (inputs.xyz.length !== count*3) throw new Error('Tyre vertex count mismatch');
            const {fixed,bands} = splitTyre(inputs,primitives[i],fractions);
            const surface = (part, reuse) => ({
                material:p.material, indices:add(part.indices,'indices'),
                attributes:reuse ? p.attributes : {
                    POSITION:add(part.xyz,'POSITION'), NORMAL:add(part.normals,'NORMAL')
                }
            });
            if (fixed.indices.length) {
                // A Draco primitive decodes its original indices. Independent indices
                // for the tread require explicit positions and normals in that case.
                tread.push(surface(fixed,!p.extensions?.KHR_draco_mesh_compression));
            }
            bands.forEach((part,k) => {
                if (part.indices.length) rings[k].primitives.push(surface(part,false));
            });
        }
        if (!tread.length || rings.some(r => !r.primitives.length)) throw new Error('Missing tread or tyre ring');
        mesh.primitives = tread;
        const indices = rings.map(ring => json.meshes.push(ring)-1);
        for (const node of json.nodes.filter(n => n.mesh === meshIndex)) {
            if (node.weights?.length) throw new Error('Unexpected tyre node weights');
            node.children ??= [];
            for (const [i,index] of indices.entries()) {
                node.children.push(json.nodes.push({name:'ImpulseTyre'+RINGS[i],mesh:index})-1);
            }
        }
    }
    return finish();
}

module.exports = {encodeTyreBody};
