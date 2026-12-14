// Measure the catalog rim once, in the same radius-one frame as the Web viewer.
const {localMatrix, multiply, IDENTITY} = require('./NativeSceneWindAssets.cjs');

const FRACTIONS = [.99, .97, .95, .92, .88, .84, .80];
const RAYS = 48;
const GRID = 24;

function bounds() {
    return [[Infinity, Infinity, Infinity], [-Infinity, -Infinity, -Infinity]];
}

function expand(box, x, y, z) {
    box[0][0] = Math.min(box[0][0], x);
    box[0][1] = Math.min(box[0][1], y);
    box[0][2] = Math.min(box[0][2], z);
    box[1][0] = Math.max(box[1][0], x);
    box[1][1] = Math.max(box[1][1], y);
    box[1][2] = Math.max(box[1][2], z);
}

function worldPositions({json}, decode) {
    const meshes = [], box = bounds(), visiting = new Set();
    function visit(id, parent) {
        const node = json.nodes?.[id];
        if (!node || visiting.has(id)) throw new Error('Invalid rim hierarchy');
        visiting.add(id);
        const m = multiply(parent, localMatrix(node));
        for (const primitive of json.meshes?.[node.mesh]?.primitives || []) {
            if ((primitive.mode ?? 4) !== 4) continue;
            const {xyz, indices} = decode(primitive);
            if (!xyz?.length || xyz.length % 3 || (indices?.length ?? xyz.length / 3) % 3)
                throw new Error('Invalid rim triangles');
            if (indices && (!indices.length || indices.some(i => !Number.isInteger(i) || i < 0 || 3*i >= xyz.length)))
                throw new Error('Invalid rim triangle index');
            const position = json.accessors?.[primitive.attributes?.POSITION];
            const storedBounds = position?.min && position?.max;
            const local = storedBounds ? [position.min,position.max] : bounds();
            const world = new Float64Array(xyz.length);
            for (let i = 0; i < xyz.length; i += 3) {
                const x = xyz[i], y = xyz[i+1], z = xyz[i+2];
                if (!Number.isFinite(x) || !Number.isFinite(y) || !Number.isFinite(z))
                    throw new Error('Nonfinite rim vertex');
                if (!storedBounds) expand(local, x, y, z);
                world[i] = m[0]*x + m[4]*y + m[8]*z + m[12];
                world[i+1] = m[1]*x + m[5]*y + m[9]*z + m[13];
                world[i+2] = m[2]*x + m[6]*y + m[10]*z + m[14];
            }
            // Box3.setFromObject transforms each primitive's local bounding box.
            for (const x of [local[0][0], local[1][0]]) {
                for (const y of [local[0][1], local[1][1]]) {
                    for (const z of [local[0][2], local[1][2]]) {
                        expand(box, m[0]*x + m[4]*y + m[8]*z + m[12],
                            m[1]*x + m[5]*y + m[9]*z + m[13],
                            m[2]*x + m[6]*y + m[10]*z + m[14]);
                    }
                }
            }
            meshes.push({world, indices, doubleSided: !!json.materials?.[primitive.material]?.doubleSided});
        }
        for (const child of node.children || []) visit(child, m);
        visiting.delete(id);
    }
    for (const id of json.scenes?.[json.scene ?? 0]?.nodes || []) visit(id, IDENTITY);
    if (!meshes.length) throw new Error('No rim triangles');
    return {meshes, box};
}

function normalization(meshes, [min, max]) {
    const [width, height, depth] = max.map((value, axis) => value-min[axis]);
    const center = max.map((value, axis) => (value+min[axis])/2);
    const xDiff = Math.abs(height-depth), yDiff = Math.abs(width-depth), zDiff = Math.abs(width-height);
    const axle = xDiff < yDiff && xDiff < zDiff ? 0 : yDiff < xDiff && yDiff < zDiff ? 1 : 2;
    const u = (axle+1)%3, v = (axle+2)%3;
    let radius = 0, sum = 0;
    for (const {world} of meshes) {
        for (let i = 0; i < world.length; i += 3) {
            radius = Math.max(radius, Math.hypot(world[i+u]-center[u], world[i+v]-center[v]));
            sum += world[i+axle]-center[axle];
        }
    }
    if (!(radius >= .0001) || !Number.isFinite(radius) || !Number.isFinite(sum))
        throw new Error('Invalid rim radius or transform');
    const s = 1/radius, sign = sum < 0 ? -1 : 1;

    // Minimal rotation from X or Y to ±Z. A reversed Z-facing rim rotates around Y.
    const matrix = axle === 0 ? [0,0,sign*s,0, 0,s,0,0, -sign*s,0,0,0, 0,0,0,1]
        : axle === 1 ? [s,0,0,0, 0,0,sign*s,0, 0,-sign*s,0,0, 0,0,0,1]
        : [sign*s,0,0,0, 0,s,0,0, 0,0,sign*s,0, 0,0,0,1];
    for (let j = 0; j < 3; j++) {
        matrix[12+j] = -matrix[j]*center[0] - matrix[4+j]*center[1] - matrix[8+j]*center[2];
    }
    return matrix;
}

function normalizeMeshes(meshes, m) {
    let minZ = Infinity, maxRadius = 0;
    for (const {world} of meshes) {
        for (let i = 0; i < world.length; i += 3) {
            const x = world[i], y = world[i+1], z = world[i+2];
            world[i] = Math.fround(m[0]*x + m[4]*y + m[8]*z + m[12]);
            world[i+1] = Math.fround(m[1]*x + m[5]*y + m[9]*z + m[13]);
            world[i+2] = Math.fround(m[2]*x + m[6]*y + m[10]*z + m[14]);
            minZ = Math.min(minZ, world[i+2]);
            maxRadius = Math.max(maxRadius, Math.hypot(world[i], world[i+1]));
        }
    }
    return {minZ, maxRadius};
}

function frontHits(meshes, radius) {
    // Bin the fixed ray origins in XY; each triangle visits just the bins it covers.
    const cells = Array.from({length: GRID*GRID}, () => []);
    const cell = value => Math.max(0, Math.min(GRID-1, Math.floor((value/radius+1)*GRID/2)));
    const trace = (x, y) => {
        const ray = {x, y, z: -Infinity};
        cells[cell(y)*GRID + cell(x)].push(ray);
        return ray;
    };
    const center = trace(0, 0);
    const angles = Array.from({length: RAYS}, (_, i) => i*2*Math.PI/RAYS);
    const bands = FRACTIONS.map(frac => angles.map(angle =>
        trace(radius*frac*Math.cos(angle), radius*frac*Math.sin(angle))));
    for (const {world, indices, doubleSided} of meshes) {
        const count = indices?.length ?? world.length / 3;
        for (let i = 0; i < count; i += 3) {
            const a = 3*(indices ? indices[i] : i), b = 3*(indices ? indices[i+1] : i+1);
            const c = 3*(indices ? indices[i+2] : i+2);
            const x = world[a], y = world[a+1], z = world[a+2];
            const bx = world[b]-x, by = world[b+1]-y, cx = world[c]-x, cy = world[c+1]-y;
            const det = bx*cy-by*cx;
            if (det === 0 || (!doubleSided && det < 0)) continue;
            const dzB = world[b+2]-z, dzC = world[c+2]-z;
            const left = cell(Math.min(x,world[b],world[c])), right = cell(Math.max(x,world[b],world[c]));
            const top = cell(Math.min(y,world[b+1],world[c+1])), bottom = cell(Math.max(y,world[b+1],world[c+1]));
            for (let row = top; row <= bottom; row++) {
                for (let col = left; col <= right; col++) {
                    for (const ray of cells[row*GRID+col]) {
                        const dx = ray.x-x, dy = ray.y-y;
                        const u = (dx*cy-dy*cx)/det, v = (bx*dy-by*dx)/det;
                        if (u < -1e-10 || v < -1e-10 || u+v > 1+1e-10) continue;
                        const hitZ = z+u*dzB+v*dzC;
                        if (hitZ <= 10 && hitZ > ray.z) ray.z = hitZ;
                    }
                }
            }
        }
    }
    return {bands, center};
}

function rimProfile(glb, decode) {
    const {meshes, box} = worldPositions(glb, decode);
    // The Web viewer leaves its experimental runout correction disabled.
    const matrix = normalization(meshes, box);
    const {minZ, maxRadius} = normalizeMeshes(meshes, matrix);
    const outerBand = [];
    for (const {world} of meshes) {
        for (let i = 0; i < world.length; i += 3) {
            if (Math.hypot(world[i],world[i+1]) > maxRadius*.85) outerBand.push(world[i+2]);
        }
    }
    outerBand.sort((a,b) => a-b);
    const p90 = outerBand[Math.floor(outerBand.length*.90)] ?? minZ;
    const {bands, center} = frontHits(meshes, maxRadius);
    let outerZ = p90;
    for (const band of bands) {
        const hits = band.map(ray => ray.z).filter(Number.isFinite).sort((a,b) => a-b);
        if (hits.length < RAYS*.5) continue;
        const median = hits[Math.floor(hits.length/2)];
        if (hits.filter(z => Math.abs(z-median) < maxRadius*.02).length >= hits.length*.6) {
            outerZ = Math.max(p90, median);
            break;
        }
    }
    return {
        matrix: matrix.map(Math.fround),
        outerZ: Math.fround(outerZ),
        halfSpan: Math.fround(Math.max(0,(outerZ-minZ)/2)),
        centerRayZ: Math.fround(Number.isFinite(center.z) ? center.z : minZ)
    };
}

module.exports = {rimProfile};
