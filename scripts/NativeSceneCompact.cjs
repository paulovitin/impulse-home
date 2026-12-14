// Compact the single embedded buffer produced by NativeSceneTyreBody.
// Keep the complete node and mesh tables, even for hidden tyre sizes.
const assert = require('node:assert/strict');
const {createHash} = require('node:crypto');
const align = n => Math.ceil(n / 4) * 4;
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const draco = 'KHR_draco_mesh_compression';
const supported = new Set([draco,'KHR_texture_basisu','KHR_materials_clearcoat',
    'KHR_materials_emissive_strength','KHR_materials_ior','KHR_materials_specular',
    'KHR_materials_transmission','KHR_materials_volume']);

function read(bytes) {
    assert(Buffer.isBuffer(bytes) && bytes.length >= 28, 'Expected GLB buffer');
    const length = bytes.readUInt32LE(12);
    assert(bytes.readUInt32LE(0) === 0x46546c67 && bytes.readUInt32LE(4) === 2 &&
        bytes.readUInt32LE(8) === bytes.length && bytes.readUInt32LE(16) === 0x4e4f534a &&
        length % 4 === 0 && length + 28 <= bytes.length &&
        bytes.readUInt32LE(length+24) === 0x004e4942, 'Invalid GLB header');
    const json = JSON.parse(bytes.toString('utf8',20,20+length));
    const size = json.buffers[0].byteLength;
    assert(json.buffers.length === 1 && !json.buffers[0].uri &&
        bytes.readUInt32LE(length+20) === align(size) &&
        length + 28 + align(size) === bytes.length, 'Expected a single embedded buffer');
    return {json, data:bytes.subarray(28+length,28+length+size)};
}

function write(json, chunks) {
    const text = Buffer.from(JSON.stringify(json));
    const length = align(text.length), size = json.buffers[0].byteLength;
    const header = Buffer.alloc(28+length,0x20);
    header.writeUInt32LE(0x46546c67,0);
    header.writeUInt32LE(2,4);
    header.writeUInt32LE(header.length+size,8);
    header.writeUInt32LE(length,12);
    header.writeUInt32LE(0x4e4f534a,16);
    text.copy(header,20);
    header.writeUInt32LE(size,20+length);
    header.writeUInt32LE(0x004e4942,24+length);
    return Buffer.concat([header,...chunks]);
}

// An extension may reference either table. Refuse unhandled layouts before
// renumbering, including extensions missing from extensionsUsed.
class UnsupportedLayout extends Error {}

function checkExtensions(json) {
    function check(key) {
        if (!supported.has(key)) throw new UnsupportedLayout('Unsupported GLB extension: '+key);
    }
    function visit(value) {
        if (!value || typeof value !== 'object') return;
        for (const [key,child] of Object.entries(value)) {
            if (key === 'extras') continue;
            if (key === 'extensions') Object.keys(child).forEach(check);
            visit(child);
        }
    }
    (json.extensionsUsed || []).forEach(check);
    (json.extensionsRequired || []).forEach(check);
    visit(json);
}

function references(json) {
    const accessors = [], views = [];
    for (const image of json.images || []) if ('bufferView' in image) views.push(image);
    for (const mesh of json.meshes) for (const p of mesh.primitives) {
        if (p.extensions?.[draco]) views.push(p.extensions[draco]);
        if ('indices' in p) accessors.push([p,'indices']);
        for (const attributes of [p.attributes,...(p.targets || [])]) {
            for (const key of Object.keys(attributes)) accessors.push([attributes,key]);
        }
    }
    for (const skin of json.skins || []) {
        if ('inverseBindMatrices' in skin) accessors.push([skin,'inverseBindMatrices']);
    }
    for (const animation of json.animations || []) for (const sampler of animation.samplers) {
        accessors.push([sampler,'input'],[sampler,'output']);
    }
    return {accessors,views};
}

// Replaced tyre indices can sit inside a shared index view. Copy each
// remaining range once, preserving its component alignment.
function packIndices(data, accessors) {
    const offsets = new Map(), chunks = [];
    let size = 0;
    accessors.sort((a,b) => (a.byteOffset || 0) - (b.byteOffset || 0));
    for (const a of accessors) {
        const width = ({5121:1,5123:2,5125:4})[a.componentType];
        const start = a.byteOffset ?? 0;
        const end = start + a.count*width;
        assert(a.type === 'SCALAR' && width && Number.isSafeInteger(start) && start >= 0 &&
            start%width === 0 && Number.isSafeInteger(a.count) && a.count > 0 &&
            end <= data.length, 'Invalid index range');
        const part = data.subarray(start,end);
        const key = width+'-'+hash(part);
        if (!offsets.has(key)) {
            const offset = Math.ceil(size/width)*width;
            chunks.push(Buffer.alloc(offset-size),part);
            offsets.set(key,offset);
            size = offset + part.length;
        }
        a.byteOffset = offsets.get(key);
    }
    return Buffer.concat(chunks);
}

function compactBody(bytes) {
    const {json,data} = read(bytes);
    checkExtensions(json);
    const refs = references(json);
    const used = new Set(refs.accessors.map(([object,key]) => object[key]));
    const remap = new Map(), byView = new Map();
    json.accessors = json.accessors.filter((a,i) => {
        if (!used.has(i)) return false;
        if (a.sparse) throw new UnsupportedLayout('Unsupported sparse accessor');
        remap.set(i,remap.size);
        if ('bufferView' in a) {
            if (!byView.has(a.bufferView)) byView.set(a.bufferView,[]);
            byView.get(a.bufferView).push(a);
        }
        return true;
    });
    assert.equal(used.size,remap.size,'Invalid accessor reference');
    for (const [object,key] of refs.accessors) object[key] = remap.get(object[key]);

    const whole = new Set(refs.views.map(o => o.bufferView));
    const unique = new Map(), mapping = new Map(), table = [], chunks = [];
    let size = 0;
    for (const [i,view] of json.bufferViews.entries()) {
        if (!whole.has(i) && !byView.has(i)) continue;
        const {byteOffset = 0,byteLength,...meta} = view;
        assert(meta.buffer === 0 && Number.isSafeInteger(byteOffset) && byteOffset >= 0 &&
            Number.isSafeInteger(byteLength) && byteLength > 0 &&
            byteOffset + byteLength <= data.length, 'Invalid buffer view');
        let part = data.subarray(byteOffset,byteOffset+byteLength);
        if (meta.target === 34963 && !whole.has(i) && !meta.byteStride) {
            part = packIndices(part,byView.get(i));
        }
        const key = JSON.stringify(meta)+hash(part);
        if (!unique.has(key)) {
            unique.set(key,table.length);
            table.push({...meta,byteOffset:size,byteLength:part.length});
            chunks.push(part,Buffer.alloc(align(part.length)-part.length));
            size += align(part.length);
        }
        mapping.set(i,unique.get(key));
    }
    for (const object of [...refs.views,...json.accessors]) {
        if (!('bufferView' in object)) continue;
        assert(mapping.has(object.bufferView),'Invalid buffer view reference');
        object.bufferView = mapping.get(object.bufferView);
    }
    json.bufferViews = table;
    json.buffers[0].byteLength = size;
    return write(json,chunks);
}

// A local viewerAssetsDir can include a valid extension we cannot remap.
// Keep the baked body intact in that case. Corrupt inputs still fail the build.
function compactIfSupported(bytes, name, warn = console.warn) {
    try {
        return compactBody(bytes);
    } catch (error) {
        if (!(error instanceof UnsupportedLayout)) throw error;
        warn(name + ': skipping GLB compaction. ' + error.message);
        return bytes;
    }
}

module.exports = {compactBody,compactIfSupported,read,write};
