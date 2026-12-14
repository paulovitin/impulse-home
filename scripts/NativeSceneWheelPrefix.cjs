// Run after compactBody. Keep the HEV intact and expose the donor as a prefix
// so a compressed APK needs only a short sequential read when switching to GT.
const assert = require('node:assert/strict');
const {createHash} = require('node:crypto');
const {read,write} = require('./NativeSceneCompact.cjs');
const rings = ['Base','19','20','21','22'].map(s => 'ImpulseTyre'+s);
const align = n => Math.ceil(n/4)*4;

function wheelPrefix(bytes) {
    if (bytes == null) return null;
    const {json:hev,data} = read(bytes);
    const donor = {
        asset:{version:'2.0'},scene:0,scenes:[{nodes:[]}],nodes:[],meshes:[],
        materials:[],textures:[],images:[],samplers:[],accessors:[],bufferViews:[],
        buffers:[{byteLength:0}],extensionsUsed:['KHR_texture_basisu'],
        extensionsRequired:['KHR_texture_basisu']
    };
    const views = new Map(), accessors = new Map(), materials = new Map(), meshes = new Map();
    function view(id) {
        assert(hev.bufferViews[id],'Missing donor view');
        if (!views.has(id)) views.set(id,views.size);
        return views.get(id);
    }
    function accessor(id) {
        if (!accessors.has(id)) {
            const a = hev.accessors[id];
            assert(a && !a.sparse,'Invalid donor accessor');
            accessors.set(id,donor.accessors.length);
            donor.accessors.push({...a,bufferView:view(a.bufferView)});
        }
        return accessors.get(id);
    }
    function material(id,label) {
        assert.equal(hev.materials[id]?.name,label,'Unexpected donor material');
        if (materials.has(id)) return materials.get(id);
        const m = structuredClone(hev.materials[id]);
        const pbr = m.pbrMetallicRoughness;
        const coat = m.extensions?.KHR_materials_clearcoat;
        assert(Object.keys(m.extensions || {}).every(k => k === 'KHR_materials_clearcoat') &&
            !m.normalTexture && !m.occlusionTexture && !m.emissiveTexture && !pbr.metallicRoughnessTexture &&
            !Object.keys(coat || {}).some(k => k.endsWith('Texture')), 'Unsupported wheel material');
        if (coat && !donor.extensionsUsed.includes('KHR_materials_clearcoat')) {
            donor.extensionsUsed.push('KHR_materials_clearcoat');
        }
        if (label === 'Break') {
            const tex = structuredClone(hev.textures[pbr.baseColorTexture.index]);
            const basis = tex.extensions?.KHR_texture_basisu;
            assert(basis && tex.source === undefined,'Expected embedded brake texture');
            const image = structuredClone(hev.images[basis.source]);
            assert(image.mimeType === 'image/ktx2' && !image.uri,'Invalid brake image');
            image.bufferView = view(image.bufferView);
            basis.source = donor.images.push(image)-1;
            if (tex.sampler !== undefined) {
                assert(hev.samplers[tex.sampler],'Missing brake sampler');
                tex.sampler = donor.samplers.push(hev.samplers[tex.sampler])-1;
            }
            pbr.baseColorTexture.index = donor.textures.push(tex)-1;
        } else {
            assert(!pbr.baseColorTexture,'Unexpected tyre texture');
        }
        materials.set(id,donor.materials.push(m)-1);
        return materials.get(id);
    }
    let shared;
    function mesh(id,label) {
        const src = hev.meshes[id];
        assert(src?.primitives.length === 1,'Expected single wheel primitive');
        const p = src.primitives[0];
        const mat = material(p.material,label);
        if (!meshes.has(id)) {
            assert(!p.targets && !p.extensions && (p.mode ?? 4) === 4 && p.attributes.POSITION !== undefined,
                'Unsupported wheel geometry');
            const copy = structuredClone(p);
            copy.material = mat;
            copy.indices = accessor(p.indices);
            for (const k in copy.attributes) copy.attributes[k] = accessor(p.attributes[k]);
            if (label === 'Break') shared = hev.accessors[p.indices].bufferView;
            meshes.set(id,donor.meshes.push({primitives:[copy]})-1);
        }
        return meshes.get(id);
    }

    // Retain transform ancestors, including mirrored instances, but never body geometry.
    const seen = new Set();
    let brakes = 0, top = 0, side = 0;
    function visit(id,ringLabel) {
        assert(!seen.has(id),'Repeated HEV node');
        seen.add(id);
        const n = hev.nodes[id];
        let label = ringLabel;
        if (ringLabel) {
            assert(!n.children?.length,'Unexpected ring child');
        } else if (/^Break_Disks(?:_\d+)?$/.test(n.name)) {
            brakes++;
            label = 'Break';
        } else if (n.name === 'hub_lb' || n.name === 'hub_lb_1') {
            assert.deepEqual(n.children?.map(c => hev.nodes[c].name),rings,'Incomplete tyre rings');
            if (n.name === 'hub_lb') { top++; label = 'Tire Top'; }
            else { side++; label = 'Tire Side'; }
        }
        const children = (n.children || []).map(i => visit(i,label && label !== 'Break' ? label : null))
            .filter(i => i !== null);
        if (!label && !children.length) return null;
        assert(n.skin === undefined && !n.extensions,'Unsupported wheel node');
        const {name,matrix,translation,rotation,scale} = n;
        const out = {name,matrix,translation,rotation,scale};
        if (children.length) out.children = children;
        if (label) out.mesh = mesh(n.mesh,label);
        return donor.nodes.push(out)-1;
    }
    donor.scenes[0].nodes = hev.scenes[hev.scene ?? 0].nodes.map(i => visit(i)).filter(i => i !== null);
    assert.deepEqual([brakes,top,side,donor.materials.length],[4,4,4,3],'Incomplete HEV wheels');
    if (!donor.samplers.length) delete donor.samplers;

    // compactBody packs indices in accessor order. The brake indices precede
    // the body indices in their shared view. Expose just the brake end.
    const order = [...views.keys()].filter(i => i !== shared);
    order.push(shared,...hev.bufferViews.map((_,i) => i).filter(i => !views.has(i)));
    const bin = Buffer.alloc(data.length);
    let cursor = 0;
    for (const id of order) {
        const v = hev.bufferViews[id], start = v.byteOffset ?? 0;
        assert(start >= 0 && start+v.byteLength <= data.length,'Invalid source view');
        data.copy(bin,cursor,start,start+v.byteLength);
        v.byteOffset = cursor;
        cursor += align(v.byteLength);
    }
    assert.equal(cursor,data.length,'Expected compact HEV buffer');
    donor.bufferViews = [...views.keys()].map(i => ({...hev.bufferViews[i]}));
    const last = donor.bufferViews[views.get(shared)];
    assert(last.target === 34963 && !last.byteStride,'Expected brake indices');
    const end = Math.max(...donor.accessors.filter(a => a.bufferView === views.get(shared)).map(a => {
        const width = ({5121:1,5123:2,5125:4})[a.componentType];
        assert(a.type === 'SCALAR' && width,'Invalid donor indices');
        return (a.byteOffset ?? 0)+a.count*width;
    }));
    assert(end > 0 && end <= last.byteLength,'Invalid brake index range');
    last.byteLength = end;
    const size = donor.buffers[0].byteLength = align(last.byteOffset+end);
    const body = write(hev,[bin]), head = write(donor,[]);
    const skip = body.length-bin.length;
    assert(skip <= 2097152 && size <= 8388608 && head.length <= 131072,'Oversized donor');
    const header = Buffer.alloc(48);
    header.write('WHL1');
    header.writeUInt32BE(skip,4);
    header.writeUInt32BE(size,8);
    header.writeUInt32BE(head.length,12);
    createHash('sha256').update(head).update(bin.subarray(0,size)).digest().copy(header,16);
    return {body,recipe:Buffer.concat([header,head])};
}

// A private viewerAssetsDir can supply a different wheel layout. Keep the
// usable compacted car in that case and let GT retain its own tyres.
function wheelsIfSupported(bytes, warn = console.warn) {
    try {
        return wheelPrefix(bytes);
    } catch (error) {
        warn('HEV wheel donor unavailable. ' + error.message);
        return null;
    }
}

module.exports = {wheelsIfSupported};
