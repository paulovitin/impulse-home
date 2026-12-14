// Offline comparison of self-contained native body GLBs. No encoder or decoder dependencies.
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

function check(condition, message) {
    if (!condition) throw new Error(message);
}

function digest(value) {
    const bytes = Buffer.isBuffer(value) ? value : JSON.stringify(value, (_, v) =>
        v && typeof v === 'object' && !Array.isArray(v)
            ? Object.fromEntries(Object.keys(v).sort().map(k => [k, v[k]])) : v);
    return createHash('sha256').update(bytes).digest('hex');
}

function parse(bytes) {
    const word = offset => bytes.readUInt32LE(offset);
    check(word(0) === 0x46546c67 && word(4) === 2 && word(8) === bytes.length, 'invalid GLB');
    const bin = 20 + word(12);
    check(word(16) === 0x4e4f534a && word(bin + 4) === 0x004e4942 &&
        bin + 8 + word(bin) === bytes.length, 'invalid chunks');
    const json = JSON.parse(bytes.toString('utf8', 20, bin));
    const size = json.buffers[0].byteLength;
    check(json.buffers.length === 1 && !json.buffers[0].uri && size <= word(bin) &&
        word(bin) - size < 4, 'expected one embedded buffer');
    const data = bytes.subarray(bin + 8, bin + 8 + size);
    return { json, data };
}

function ref(table, index) {
    check(Number.isInteger(index) && table?.[index] !== undefined, 'invalid reference');
    return table[index];
}

// Reject unrecognized extension payloads: a numeric field could be an accessor
// index, making it unsafe to classify a descriptor as unreferenced.
const supported = new Set([
    'KHR_draco_mesh_compression', 'KHR_texture_basisu', 'KHR_materials_clearcoat',
    'KHR_materials_emissive_strength', 'KHR_materials_ior', 'KHR_materials_specular',
    'KHR_materials_transmission', 'KHR_materials_volume', 'EXT_mesh_gpu_instancing'
]);
function checkExtensions(obj) {
    if (!obj || typeof obj !== 'object') return;
    for (const key of Object.keys(obj.extensions ?? {}))
        check(supported.has(key), 'unsupported extension');
    for (const [key, value] of Object.entries(obj))
        if (key !== 'extras') checkExtensions(value);
}

function describe(bytes) {
    const { json, data } = parse(bytes);
    checkExtensions(json);
    const { buffers, bufferViews, accessors, images = [], textures = [], samplers = [],
        materials = [], meshes, nodes, scenes, animations = [], ...metadata } = json;

    function view(index) {
        const { buffer, byteOffset = 0, byteLength, extensions } = ref(bufferViews, index);
        check(buffer === 0 && !extensions && byteOffset >= 0 && byteLength > 0 &&
            byteOffset + byteLength <= data.length, 'invalid or unsupported buffer view');
        return data.subarray(byteOffset, byteOffset + byteLength);
    }

    // Hash the element sequence, excluding interleaved attributes and padding.
    const values = accessors.map(({ bufferView, byteOffset = 0, ...a }) => {
        check(!a.sparse, 'sparse accessors unsupported');
        if (bufferView === undefined) return digest(a); // Draco descriptors
        const size = {5120:1, 5121:1, 5122:2, 5123:2, 5125:4, 5126:4}[a.componentType];
        const width = size * {SCALAR:1, VEC2:2, VEC3:3, VEC4:4, MAT4:16}[a.type];
        const source = view(bufferView);
        const stride = bufferViews[bufferView].byteStride ?? width;
        check(a.count > 0 && byteOffset >= 0 && stride >= width &&
            byteOffset + (a.count - 1) * stride + width <= source.length, 'invalid accessor');
        const packed = source.subarray(byteOffset, byteOffset + width * a.count);
        const hash = createHash('sha256');
        if (stride === width) hash.update(packed);
        else for (let i = 0, p = byteOffset; i < a.count; i++, p += stride)
            hash.update(source.subarray(p, p + width));
        return digest([a, hash.digest('hex')]);
    });
    const referenced = new Set();
    function accessor(index) {
        referenced.add(index);
        return ref(values, index);
    }
    const attributes = map => {
        for (const key of Object.keys(map)) map[key] = accessor(map[key]);
    };

    const pictures = images.map(({bufferView, ...image}) => digest([image, digest(view(bufferView))]));
    for (const texture of textures) {
        if ('sampler' in texture) texture.sampler = ref(samplers, texture.sampler);
        for (const source of [texture, ...Object.values(texture.extensions ?? {})])
            if ('source' in source) source.source = ref(pictures, source.source);
    }
    function resolveTextures(obj) {
        for (const [key, value] of Object.entries(obj)) {
            if (!value || typeof value !== 'object' || key === 'extras') continue;
            if (key.endsWith('Texture') && 'index' in value) value.index = ref(textures, value.index);
            else resolveTextures(value);
        }
    }
    materials.forEach(resolveTextures);
    let draco = 0;
    for (const mesh of meshes) for (const primitive of mesh.primitives) {
        attributes(primitive.attributes);
        primitive.targets?.forEach(attributes);
        if ('indices' in primitive) primitive.indices = accessor(primitive.indices);
        if ('material' in primitive) primitive.material = ref(materials, primitive.material);
        const compressed = primitive.extensions?.KHR_draco_mesh_compression;
        if (compressed) {
            compressed.bufferView = digest(view(compressed.bufferView));
            draco++;
        }
    }

    // Scene traversal gives stable node identities even for identical animated siblings.
    const ids = new Map();
    const ordered = [];
    function visit(index) {
        if (ids.has(index)) return ids.get(index);
        const node = ref(nodes, index);
        ids.set(index, ordered.length);
        ordered.push(node);
        if ('mesh' in node) node.mesh = ref(meshes, node.mesh);
        const instances = node.extensions?.EXT_mesh_gpu_instancing;
        if (instances) attributes(instances.attributes);
        if (node.children) node.children = node.children.map(visit);
        return ids.get(index);
    }
    for (const scene of scenes) scene.nodes = scene.nodes.map(visit);
    nodes.forEach((_, i) => visit(i));
    for (const skin of metadata.skins ?? []) {
        skin.joints = skin.joints.map(visit);
        if ('skeleton' in skin) skin.skeleton = visit(skin.skeleton);
        if ('inverseBindMatrices' in skin) skin.inverseBindMatrices = accessor(skin.inverseBindMatrices);
    }
    for (const animation of animations) {
        for (const s of animation.samplers) {
            s.input = accessor(s.input);
            s.output = accessor(s.output);
        }
        for (const channel of animation.channels) {
            channel.sampler = ref(animation.samplers, channel.sampler);
            channel.target.node = visit(channel.target.node);
        }
        animation.samplers = animation.samplers.map(digest).sort();
    }
    const unique = hashes => [...new Set(hashes)].sort();
    // Every binding above contains its own digest. Deduplicating descriptors
    // cannot hide a rewired index, attribute, animation sampler or skin.
    const active = values.filter((_, i) => referenced.has(i));
    const parts = { metadata, accessors:unique(active), images:unique(pictures),
        samplers:unique(samplers.map(digest)), textures:unique(textures.map(digest)),
        materials:unique(materials.map(digest)), meshes:unique(meshes.map(digest)),
        nodes:ordered, scenes, animations };
    const unused = values.filter((_, i) => !referenced.has(i));
    return { parts, unused, counts:{nodes:nodes.length, meshes:meshes.length, draco,
        accessors:accessors.length, images:images.length, animations:animations.length} };
}

export function compareBodies(original, optimized) {
    const a = describe(original);
    const b = describe(optimized);
    const changed = Object.keys(a.parts).filter(k => digest(a.parts[k]) !== digest(b.parts[k]));
    if (b.unused.some(hash => !a.unused.includes(hash))) changed.push('unusedAccessors');
    return {ok:changed.length === 0, originalBytes:original.length, optimizedBytes:optimized.length,
        ...a.counts, unusedAccessors:[a.unused.length, b.unused.length], changed};
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
    try {
        check(process.argv.length === 4, 'expected original.glb optimized.glb');
        const result = compareBodies(readFileSync(process.argv[2]), readFileSync(process.argv[3]));
        console.log(JSON.stringify(result));
        if (!result.ok) process.exitCode = 1;
    } catch (error) {
        console.log(JSON.stringify({ok:false, error:error.code ?? error.message}));
        process.exitCode = 1;
    }
}
