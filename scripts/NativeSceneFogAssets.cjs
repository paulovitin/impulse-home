// Bake the small set of lamp surfaces using the repository's offline Draco decoder.
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const wind = require('./NativeSceneWindAssets.cjs');
const ground = require('./NativeSceneGroundAssets.cjs');
const openings = require('./NativeSceneOpeningAssets.cjs');
const {rimProfile} = require('./NativeSceneRimAssets.cjs');
const {tyreProfile, tyreMorphs} = require('./NativeSceneTyreAssets.cjs');
const {plateFrames} = require('./NativeScenePlateAssets.cjs');
const {encodeTyreBody} = require('./NativeSceneTyreBody.cjs');
const {compactIfSupported} = require('./NativeSceneCompact.cjs');
const {wheelsIfSupported} = require('./NativeSceneWheelPrefix.cjs');

const front = new Set(['HeadlightMain', 'Headlight High Beam', 'Fog Front']);
const rear = new Set(['Glass (Rear Lights)', 'Reflecting Red']);
const decoderDirectory = path.resolve(__dirname, '../vendor/draco');

async function loadDecoder() {
    const source = fs.readFileSync(path.join(decoderDirectory, 'draco_wasm_wrapper.js'), 'utf8');
    const load = vm.compileFunction(source + '\nreturn DracoDecoderModule;', ['require', '__dirname'],
        {filename: 'draco_wasm_wrapper.js'});
    const createModule = load(require, decoderDirectory);
    return createModule({wasmBinary: fs.readFileSync(path.join(decoderDirectory, 'draco_decoder.wasm'))});
}

function readGlb(file) {
    const bytes = fs.readFileSync(file);
    const length = bytes.readUInt32LE(12);
    return {
        data: bytes.subarray(length + 28),
        json: JSON.parse(bytes.toString('utf8', 20, length + 20))
    };
}

function accessor(glb, index, width) {
    const description = glb.json.accessors[index];
    if (!description) return null;
    const view = glb.json.bufferViews[description.bufferView];
    const offset = (view.byteOffset || 0) + (description.byteOffset || 0);
    const type = {
        5121: [1, 'readUInt8'], 5123: [2, 'readUInt16LE'], 5125: [4, 'readUInt32LE'], 5126: [4, 'readFloatLE']
    }[description.componentType];
    if (!type) throw new Error('Unsupported lamp accessor type ' + description.componentType);
    const [bytes, method] = type;
    const stride = view.byteStride || width * bytes;
    return Array.from({length: description.count * width}, (_, i) =>
        glb.data[method](offset + Math.floor(i / width) * stride + (i % width) * bytes));
}

function decodePrimitive(draco, glb, primitive, positionsOnly = false, withNormals = false) {
    const extension = primitive.extensions?.KHR_draco_mesh_compression;
    if (!extension) {
        const xyz = accessor(glb, primitive.attributes.POSITION, 3);
        if (positionsOnly) return xyz;
        return {
            xyz,
            ...(withNormals ? {normals:accessor(glb, primitive.attributes.NORMAL, 3)} : {}),
            uv: accessor(glb, primitive.attributes.TEXCOORD_0, 2),
            indices: accessor(glb, primitive.indices, 1)
        };
    }
    const view = glb.json.bufferViews[extension.bufferView];
    const offset = view.byteOffset || 0;
    const input = new draco.DecoderBuffer();
    const decoder = new draco.Decoder();
    const mesh = new draco.Mesh();
    const values = new draco.DracoFloat32Array();
    const face = positionsOnly ? null : new draco.DracoInt32Array();
    try {
        input.Init(glb.data.subarray(offset, offset + view.byteLength), view.byteLength);
        const status = decoder.DecodeBufferToMesh(input, mesh);
        if (!status.ok()) throw new Error(status.error_msg());
        function decodeAttribute(name) {
            const id = extension.attributes[name];
            if (id === undefined) return null;
            const attribute = decoder.GetAttributeByUniqueId(mesh, id);
            decoder.GetAttributeFloatForAllPoints(mesh, attribute, values);
            return Array.from({length: values.size()}, (_, i) => values.GetValue(i));
        }
        const xyz = decodeAttribute('POSITION');
        if (positionsOnly) return xyz;
        const indices = [];
        for (let i = 0; i < mesh.num_faces(); i++) {
            decoder.GetFaceFromMesh(mesh, i, face);
            indices.push(face.GetValue(0), face.GetValue(1), face.GetValue(2));
        }
        return {xyz, uv: decodeAttribute('TEXCOORD_0'), indices,
            ...(withNormals ? {normals:decodeAttribute('NORMAL')} : {})};
    } finally {
        if (face) draco.destroy(face);
        [values, mesh, decoder, input].forEach(value => draco.destroy(value));
    }
}

function surfaces(draco, glb, cache) {
    const byMaterial = glb.json.materials;
    const result = [];
    for (const node of glb.json.nodes) {
        if (node.mesh === undefined || !node.name) continue;
        const mesh = glb.json.meshes[node.mesh];
        mesh.primitives.forEach((primitive, number) => {
            const material = byMaterial[primitive.material]?.name;
            const lensCover = material === 'Glass (Rear)' && node.name === '13_Headlight_Map_c';
            const group = front.has(material) ? 1 : rear.has(material) || lensCover ? 2 : 0;
            if (!group) return;
            // Three reserves the enclosing node name first, then names the primitive meshes.
            const name = mesh.primitives.length === 1 ? node.name
                : (mesh.name || 'mesh_' + node.mesh) + '_' + (number + 1);
            let geometry = cache.get(primitive);
            if (!geometry) {
                geometry = decodePrimitive(draco, glb, primitive);
                cache.set(primitive, geometry);
            }
            result.push({id: name + '|' + material, entity: node.name, primitive: number, group, ...geometry});
        });
    }
    return result;
}

function encode(geometries) {
    const chunks = [];
    function int(value) {
        const bytes = Buffer.alloc(4);
        bytes.writeUInt32BE(value);
        chunks.push(bytes);
    }
    function string(value) {
        const bytes = Buffer.from(value, 'utf8');
        int(bytes.length);
        chunks.push(bytes);
    }
    int(0x49464f47); // IFOG
    int(1);
    int(geometries.length);
    for (const {id, entity, primitive, group, xyz, uv, indices} of geometries) {
        if (!xyz || !indices || xyz.length % 3 || indices.length % 3) {
            throw new Error('Invalid geometry for ' + id);
        }
        string(id);
        string(entity);
        int(primitive);
        int(group);
        const count = xyz.length / 3;
        const floats = Buffer.alloc(count * 20);
        int(count);
        for (let i = 0; i < count; i++) {
            for (let j = 0; j < 3; j++) floats.writeFloatBE(xyz[i * 3 + j], i * 20 + j * 4);
            for (let j = 0; j < 2; j++) floats.writeFloatBE(uv ? uv[i * 2 + j] : 0, i * 20 + (j + 3) * 4);
        }
        chunks.push(floats);
        int(indices.length);
        const faces = Buffer.alloc(indices.length * 4);
        indices.forEach((value, i) => faces.writeUInt32BE(value, i * 4));
        chunks.push(faces);
    }
    return Buffer.concat(chunks);
}

// Emit compact measurements only. No source mesh is duplicated in the APK.
function encodeWheels(cars, rims) {
    const header = Buffer.from('RIM1....');
    header.writeUInt16BE(cars.size, 4);
    header.writeUInt16BE(rims.size, 6);
    const blocks = [header];
    function write(name, values, count) {
        if (!/^[ -~]+$/.test(name) || values.length !== count || !values.every(Number.isFinite)) {
            throw new Error('Invalid wheel measurement for ' + name);
        }
        const bytes = Buffer.alloc(2 + name.length + values.length * 4);
        bytes.writeUInt16BE(name.length);
        bytes.write(name, 2, 'ascii');
        values.forEach((value, i) => bytes.writeFloatBE(value, 2 + name.length + i * 4));
        blocks.push(bytes);
    }
    for (const [name, p] of cars) {
        // The web measurements use the first tyre mesh as their origin. Filament's
        // pivot sits at the centre of the complete tyre. Shift both faces equally.
        const shift = p.outerFaces[0] - p.halfSpans[0];
        const faces = p.outerFaces.map(face => face - shift);
        write(name, [p.caliper - shift, ...p.radii, ...faces, ...p.halfSpans], 13);
    }
    for (const [name, p] of rims) write(name, [...p.matrix, p.outerZ, p.halfSpan, p.centerRayZ], 19);
    return Buffer.concat(blocks);
}

async function main() {
    const [assets, output, windOutput, groundOutput, wheelOutput, bodyOutput] = process.argv.slice(2);
    if (!assets || !output) throw new Error('Expected the viewer asset directory and output directory');
    fs.mkdirSync(output, {recursive: true});
    if (windOutput) fs.mkdirSync(windOutput, {recursive: true});
    if (groundOutput) fs.mkdirSync(groundOutput, {recursive: true});
    if (bodyOutput) fs.mkdirSync(bodyOutput, {recursive: true});
    const recipe = wheelOutput && path.join(wheelOutput, 'hev.whl');
    if (recipe) fs.rmSync(recipe, {force: true});
    let draco;
    const cars = new Map();
    for (const trim of ['hev', 'gt']) {
        const model = path.join(assets, 'haval-h6-' + trim + '-lite.glb');
        const bodyTarget = bodyOutput && path.join(bodyOutput, path.basename(model));
        const target = path.join(output, 'scene-fog-' + trim + '.bin');
        const windTarget = windOutput && path.join(windOutput, 'haval-h6-' + trim + '-lite.bin');
        const plates = path.join(output, 'plates-' + trim + '.bin');
        const shadowTarget = groundOutput && path.join(groundOutput, 'haval-h6-' + trim + '-lite.bin');
        if (!fs.existsSync(model)) {
            if (bodyTarget) fs.rmSync(bodyTarget, {force: true});
            fs.rmSync(target, {force: true});
            fs.rmSync(plates, {force: true});
            if (windTarget) fs.rmSync(windTarget, {force: true});
            if (shadowTarget) fs.rmSync(shadowTarget, {force: true});
            continue;
        }
        const glb = readGlb(model);
        if (glb.json.extensionsUsed?.includes('KHR_draco_mesh_compression')) draco ||= await loadDecoder();
        const cache = new Map();
        fs.writeFileSync(plates, plateFrames(glb, trim, primitive => {
            const support = decodePrimitive(draco, glb, primitive, false, true);
            cache.set(primitive, support);
            return support;
        }));
        fs.writeFileSync(target, encode(surfaces(draco, glb, cache)));
        const decode = primitive => {
            if (!cache.has(primitive)) {
                const name = glb.json.materials?.[primitive.material]?.name;
                cache.set(primitive, decodePrimitive(draco, glb, primitive, false, /tire|tyre/i.test(name)));
            }
            return cache.get(primitive);
        };
        if (shadowTarget) {
            const body = ground.geometry(glb, decode);
            fs.writeFileSync(shadowTarget, ground.encode(body, openings.prepare(glb, body)));
        }
        if (bodyTarget) {
            const baked = tyreMorphs(glb, decode);
            const encoded = encodeTyreBody(glb, baked, decode);
            const compact = compactIfSupported(encoded, path.basename(model));
            // Unsupported compact layouts return the original buffer unchanged.
            const donor = trim === 'hev' && recipe && compact !== encoded ? wheelsIfSupported(compact) : null;
            fs.writeFileSync(bodyTarget, donor?.body ?? compact);
            if (donor) {
                fs.mkdirSync(wheelOutput, {recursive: true});
                fs.writeFileSync(recipe, donor.recipe);
            }
            cars.set(path.basename(model), baked.profile);
        } else if (wheelOutput) {
            cars.set(path.basename(model), tyreProfile(glb, decode));
        }
        if (windTarget) {
            const profile = wind.profile(glb, primitive => cache.get(primitive)?.xyz
                || decodePrimitive(draco, glb, primitive, true));
            fs.writeFileSync(windTarget, wind.encode(profile));
        }
    }
    if (!wheelOutput) return;
    const wheels = path.join(assets, 'wheels');
    const target = path.join(wheelOutput, 'catalog.bin');
    if (!cars.size || !fs.existsSync(wheels)) {
        fs.rmSync(target, {force: true});
        return;
    }
    const rims = new Map();
    for (const name of fs.readdirSync(wheels).filter(name => name.endsWith('.glb')).sort()) {
        const glb = readGlb(path.join(wheels, name));
        if (glb.json.extensionsUsed?.includes('KHR_draco_mesh_compression')) draco ||= await loadDecoder();
        rims.set('wheels/' + name, rimProfile(glb, primitive => decodePrimitive(draco, glb, primitive)));
    }
    fs.mkdirSync(wheelOutput, {recursive: true});
    fs.writeFileSync(target, encodeWheels(cars, rims));
}

module.exports = {loadDecoder, readGlb, decodePrimitive, encodeWheels};

if (require.main === module) main().catch(error => {
    console.error(error.message);
    process.exitCode = 1;
});
