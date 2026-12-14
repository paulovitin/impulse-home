// Bake the Web viewer's ground projection once per body. The Android renderer
// combines the two opacity fields in a single texture when a setting changes.
const {localMatrix, multiply, IDENTITY} = require('./NativeSceneWindAssets.cjs');
const SIZE = 128, EXTENT_X = 9, EXTENT_Z = 6;
const SOFTNESS = [.25, 1, 2, 3, 4];
const FLOOR = /^(floor|ground|backdrop)(?:\.\d+)?$/i;
const GLASS = /glass|window|windshield|windscreen/i;

function geometry({json}, decode) {
    const triangles = [], visiting = new Set();
    const min = [Infinity, Infinity, Infinity], max = [-Infinity, -Infinity, -Infinity];
    function visit(id, parent) {
        const node = json.nodes[id];
        if (!node || visiting.has(id)) throw new Error('Invalid ground caster hierarchy');
        if (node.extensions?.KHR_node_visibility?.visible === false || FLOOR.test(node.name)) return;
        visiting.add(id);
        const m = multiply(parent, localMatrix(node));
        for (const p of json.meshes[node.mesh]?.primitives || []) {
            const name = json.materials?.[p.material]?.name || '';
            if (FLOOR.test(name) || GLASS.test(name) || (p.mode ?? 4) !== 4) continue;
            const {xyz, indices} = decode(p);
            if (!xyz?.length || xyz.length % 3 || (indices?.length ?? xyz.length / 3) % 3)
                throw new Error('Invalid ground caster triangles');
            if (indices && (!indices.length || indices.some(i => !Number.isInteger(i) || i < 0 || 3*i >= xyz.length)))
                throw new Error('Invalid ground caster index');
            const world = new Float32Array(xyz.length);
            for (let i = 0; i < xyz.length; i += 3) {
                for (let j = 0; j < 3; j++) {
                    const value = m[j]*xyz[i] + m[4+j]*xyz[i+1] + m[8+j]*xyz[i+2] + m[12+j];
                    world[i+j] = value;
                    if (!Number.isFinite(world[i+j])) throw new Error('Nonfinite ground caster');
                    min[j] = Math.min(min[j], value);
                    max[j] = Math.max(max[j], value);
                }
            }
            triangles.push({world, indices, node: id});
        }
        for (const child of node.children || []) visit(child, m);
        visiting.delete(id);
    }
    for (const id of json.scenes[json.scene || 0].nodes) visit(id, IDENTITY);
    // The viewer normalizes each GLB to a five-unit body centered on X and Z.
    const scale = 5 / (max[0] - min[0]);
    const height = (max[1]-min[1])*scale, depth = (max[2]-min[2])*scale;
    if (![scale, Math.fround(height), Math.fround(depth)].every(v => Number.isFinite(v) && v > 0)) {
        throw new Error('No ground caster volume');
    }
    const origin = [(min[0]+max[0])/2, min[1], (min[2]+max[2])/2];
    for (const {world} of triangles) {
        for (let i = 0; i < world.length; i++) {
            world[i] = (world[i] - origin[i%3]) * scale;
            if (!Number.isFinite(world[i])) throw new Error('Nonfinite ground caster');
        }
    }
    return {triangles, height, depth, origin, scale};
}

// Depth-test both faces against a camera below the car. Empty texels have
// zero coverage, which differs from a covered texel at the maximum height.
function raster(body, size, spanX, spanZ, dx, dz, cx, cz, limit) {
    const mask = new Float32Array(size * size).fill(-1);
    const sx = size/spanX, sz = size/spanZ, origin = (size-1)/2;
    for (const {world, indices} of body.triangles) {
        const points = new Float32Array(world.length);
        for (let i = 0; i < world.length; i += 3) {
            const h = world[i+1];
            points[i] = origin + sx * (world[i] + dx * h - cx);
            points[i+1] = origin - sz * (world[i+2] + dz * h - cz);
            points[i+2] = Math.min(1, h / limit);
        }
        const count = indices ? indices.length : points.length / 3;
        for (let i = 0; i < count; i += 3) {
            const a = 3*(indices ? indices[i] : i), b = 3*(indices ? indices[i+1] : i+1);
            const c = 3*(indices ? indices[i+2] : i+2);
            const ax = points[a], ay = points[a+1], bx = points[b], by = points[b+1];
            const cx = points[c], cy = points[c+1];
            const det = (by-cy)*(ax-cx)+(cx-bx)*(ay-cy);
            if (Math.abs(det) < 1e-9) continue;
            const left = Math.max(0, Math.ceil(Math.min(ax, bx, cx)));
            const right = Math.min(size-1, Math.floor(Math.max(ax, bx, cx)));
            const top = Math.max(0, Math.ceil(Math.min(ay, by, cy)));
            const bottom = Math.min(size-1, Math.floor(Math.max(ay, by, cy)));
            for (let y = top; y <= bottom; y++) for (let x = left; x <= right; x++) {
                const u = ((by-cy)*(x-cx)+(cx-bx)*(y-cy))/det;
                const v = ((cy-ay)*(x-cx)+(ax-cx)*(y-cy))/det;
                if (u < 0 || v < 0 || u+v > 1) continue;
                const height = u*points[a+2] + v*points[b+2] + (1-u-v)*points[c+2];
                const n = y*size+x;
                if (mask[n] < 0 || height < mask[n]) mask[n] = height;
            }
        }
    }
    return mask;
}

const taps = Array.from({length:64}, (_, i) => {
    const r = Math.sqrt((i + .5) / 64), a = i * 2.399963;
    return [r*Math.cos(a), r*Math.sin(a)];
});
const kernel = [.1633, .1531, .12245, .0918, .051];
function smooth(input, size, step) {
    const out = new Float32Array(input.length);
    for (let i = 0; i < input.length; i++) {
        const coord = step === 1 ? i % size : Math.floor(i / size);
        const offset = i - coord*step;
        let sum = kernel[0] * input[i];
        for (let k = 1; k <= 4; k++) {
            const delta = Math.floor(k*1.5);
            let pair = input[offset+Math.max(0,coord-delta)*step] + input[offset+Math.min(size-1,coord+delta)*step];
            if (k % 2) pair = .5*(pair + input[offset+Math.max(0,coord-delta-1)*step]
                + input[offset+Math.min(size-1,coord+delta+1)*step]);
            sum += kernel[k] * pair;
        }
        out[i] = sum;
    }
    return out;
}

function layer(body, soft, sun) {
    // The default key light is four degrees off vertical, towards +X and -Z.
    const dx = sun ? -.0513 : 0, dz = -dx;
    const top = body.maxY ?? body.height;
    const limit = sun ? top*Math.hypot(1, dx, dz) : .6;
    const minRadius = sun ? .01 : .04 * soft / 4;
    const slope = sun ? soft : .8 * soft / 4;
    const search = minRadius + slope * limit;
    // The bake expands with the open body. Register the result to the fixed
    // ground plane so that the tyres stay put as the projection moves.
    const x0 = body.minX ?? -2.5, x1 = body.maxX ?? 2.5;
    const z0 = body.minZ ?? -body.depth/2, z1 = body.maxZ ?? body.depth/2;
    const cx = (x0+x1+dx*top)/2, cz = (z0+z1+dz*top)/2;
    const spanX = x1-x0 + Math.abs(dx)*top + 2*(search+.02);
    const spanZ = z1-z0 + Math.abs(dz)*top + 2*(search+.02);
    const size = sun ? 256 : 512;
    const mask = raster(body, size, spanX, spanZ, dx, dz, cx, cz, limit);
    const sx = size/spanX, sz = size/spanZ;
    const opacity = new Float32Array(mask.length);
    const weights = mask.map(t => t < 0 ? 0 : Math.pow(Math.max(0,1-t),sun ? .2 : 1.5));
    const tx = new Float32Array(taps.length), ty = new Float32Array(taps.length);
    for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
        const seed = (x+.5)*.06711056 + (y+.5)*.00583715;
        const angle = 2*Math.PI*52.9829189*(seed%1);
        const ca = Math.cos(angle), sa = Math.sin(angle);
        const n = y*size + x;
        let sum = Math.max(0, mask[n]), count = mask[n] >= 0 ? 1 : 0;
        for (let i = 0; i < taps.length; i++) {
            const tap = taps[i];
            tx[i] = (ca*tap[0]-sa*tap[1])*sx;
            ty[i] = (sa*tap[0]+ca*tap[1])*sz;
            const ix = Math.round(x+tx[i]*search), iy = Math.round(y+ty[i]*search);
            if (ix < 0 || ix >= size || iy < 0 || iy >= size) continue;
            const h = mask[iy*size+ix];
            if (h >= 0) { sum += h; count++; }
        }
        if (!count) continue;
        const radius = minRadius + slope * limit * sum/count;
        let covered = 0;
        for (let i = 0; i < taps.length; i++) {
            const ix = Math.round(x+tx[i]*radius), iy = Math.round(y+ty[i]*radius);
            if (ix >= 0 && ix < size && iy >= 0 && iy < size) covered += weights[iy*size+ix];
        }
        opacity[n] = covered/taps.length;
    }
    const blurred = smooth(smooth(opacity, size, 1), size, size);
    const pixels = Buffer.alloc(SIZE*SIZE);
    for (let y = 0; y < SIZE; y++) for (let x = 0; x < SIZE; x++) {
        const px = (size-1)/2 + ((x+.5-SIZE/2)*EXTENT_X/SIZE - cx)*sx;
        const py = (size-1)/2 - ((y+.5-SIZE/2)*EXTENT_Z/SIZE - cz)*sz;
        if (px < 0 || py < 0 || px >= size-1 || py >= size-1) continue;
        const fx = px%1, fy = py%1, i = Math.floor(px)+size*Math.floor(py);
        const top = blurred[i]*(1-fx)+blurred[i+1]*fx;
        const bottom = blurred[i+size]*(1-fx)+blurred[i+size+1]*fx;
        pixels[y*SIZE+x] = Math.min(255,Math.round(255*(top*(1-fy)+bottom*fy)));
    }
    return pixels;
}

function packOpeningTile(halfSun, halfContact, fullSun, fullContact) {
    const tile = Buffer.alloc(SIZE*SIZE*4);
    for (let i = 0; i < SIZE*SIZE; i++) {
        tile[4*i] = halfSun[i];
        tile[4*i+1] = halfContact[i];
        tile[4*i+2] = fullSun[i];
        tile[4*i+3] = fullContact[i];
    }
    return tile;
}

function encode(body, pose) {
    const header = Buffer.alloc(16);
    header.write('IGRD');
    header.writeUInt32BE(pose ? 2 : 1, 4);
    header.writeUInt32BE(SIZE, 8);
    header.writeUInt32BE(SOFTNESS.length, 12);
    const chunks = [header];
    for (const soft of SOFTNESS) chunks.push(layer(body, soft, true), layer(body, soft, false));
    if (pose) {
        // Each tile stores sun and contact at half travel in RG and at full
        // travel in BA. Keep the base layers first for the static fallback.
        for (const panel of [0, 1, 2, 3, 4, [0, 1, 2, 3]]) {
            const half = pose(panel, .5), full = pose(panel, 1);
            for (const soft of SOFTNESS) {
                chunks.push(packOpeningTile(layer(half, soft, true), layer(half, soft, false),
                    layer(full, soft, true), layer(full, soft, false)));
            }
        }
    }
    return Buffer.concat(chunks);
}

module.exports = {geometry, layer, encode, packOpeningTile, SIZE, SOFTNESS};
