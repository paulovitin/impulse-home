// Extract the upper silhouette in the GLB's world coordinates for the airflow animation.
const BINS = 56;
const SKIP = /wheel|tire|tyre|brake|break|hub|rim|disc|disk|caliper|floor|shadow|ground/i;
const TYRE = /^(?:tire|tyre) (?:top|side)/i;
const IDENTITY = [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1];

function localMatrix(node) {
    if (node.matrix) return node.matrix;
    const [x, y, z, w] = node.rotation || [0, 0, 0, 1];
    const [sx, sy, sz] = node.scale || [1, 1, 1];
    const [tx, ty, tz] = node.translation || [0, 0, 0];
    return [
        (1 - 2 * (y*y + z*z)) * sx, 2 * (x*y + z*w) * sx, 2 * (x*z - y*w) * sx, 0,
        2 * (x*y - z*w) * sy, (1 - 2 * (x*x + z*z)) * sy, 2 * (y*z + x*w) * sy, 0,
        2 * (x*z + y*w) * sz, 2 * (y*z - x*w) * sz, (1 - 2 * (x*x + y*y)) * sz, 0,
        tx, ty, tz, 1
    ];
}

function multiply(a, b) {
    const world = new Float64Array(16);
    for (let column = 0; column < 16; column += 4) {
        for (let row = 0; row < 4; row++) {
            world[column + row] = a[row]*b[column] + a[row+4]*b[column+1]
                + a[row+8]*b[column+2] + a[row+12]*b[column+3];
        }
    }
    return world;
}

function profile(glb, positions) {
    const {json} = glb;
    const samples = [];
    const ancestors = new Set();
    let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity, tyreY = Infinity;
    function visit(index, parent, excluded) {
        const node = json.nodes[index];
        if (!node || ancestors.has(index)) throw new Error('Invalid scene node in wind profile');
        if (node.extensions?.KHR_node_visibility?.visible === false) return;
        ancestors.add(index);
        const m = multiply(parent, localMatrix(node));
        const skipNode = excluded || SKIP.test(node.name || '');
        if (node.mesh !== undefined) {
            const mesh = json.meshes[node.mesh];
            const skipMesh = skipNode || SKIP.test(mesh.name || '');
            for (const primitive of mesh.primitives) {
                const material = json.materials?.[primitive.material]?.name || '';
                const tire = TYRE.test(material);
                if ((skipMesh && !tire) || /^floor$/i.test(material)) continue;
                const xyz = positions(primitive);
                if (!xyz || !xyz.length || xyz.length % 3) throw new Error('Missing mesh positions in wind profile');
                const step = xyz.length / 3 > 15000 ? 4 : 1;
                const points = tire ? null : new Float64Array(Math.ceil(xyz.length / 3 / step) * 2);
                for (let i = 0, at = 0; i < xyz.length; i += 3) {
                    const x = m[0]*xyz[i] + m[4]*xyz[i+1] + m[8]*xyz[i+2] + m[12];
                    const y = m[1]*xyz[i] + m[5]*xyz[i+1] + m[9]*xyz[i+2] + m[13];
                    if (!Number.isFinite(x) || !Number.isFinite(y)) throw new Error('Nonfinite mesh position in wind profile');
                    if (tire) {
                        tyreY = Math.min(tyreY, y);
                        continue;
                    }
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                    if (i % (step * 3) === 0) {
                        points[at++] = x;
                        points[at++] = y;
                    }
                }
                if (points) samples.push(points);
            }
        }
        for (const child of node.children || []) visit(child, m, skipNode);
        ancestors.delete(index);
    }
    for (const root of json.scenes[json.scene || 0].nodes || []) visit(root, IDENTITY, false);
    const ground = Number.isFinite(tyreY) ? tyreY : minY;
    const height = maxY - ground;
    const span = maxX - minX;
    if (!(span > 0) || !(height > 0)) throw new Error('No vehicle silhouette in wind profile');
    const clearance = height * .02;
    const start = minX - span * .025, end = maxX + span * .025;
    const bins = new Float64Array(BINS).fill(-Infinity);
    for (const points of samples) {
        for (let i = 0; i < points.length; i += 2) {
            // The legacy sampler walks along -X, from the rear toward the nose.
            const b = Math.min(BINS - 1, Math.floor((end - points[i]) * BINS / (end - start)));
            bins[b] = Math.max(bins[b], points[i+1]);
        }
    }
    const sampled = bins.reduce((count, y) => count + Number(Number.isFinite(y)), 0);
    let last = ground + height * .5;
    for (let i = 0; i < BINS; i++) {
        if (Number.isFinite(bins[i])) last = bins[i];
        else bins[i] = last;
    }
    const smoothed = bins.slice();
    for (let pass = 0; pass < 2; pass++) {
        for (let i = 1; i < BINS - 1; i++) smoothed[i] = bins[i-1] * .25 + bins[i] * .5 + bins[i+1] * .25;
        bins.set(smoothed);
    }
    return {start, end, sampled, heights: bins.reverse().map(y => y + clearance)};
}

function encode({start, end, heights}) {
    const data = Buffer.alloc(16 + BINS * 4);
    data.write('IWIN');
    data.writeUInt32BE(1, 4);
    data.writeFloatBE(start, 8);
    data.writeFloatBE(end, 12);
    heights.forEach((value, i) => data.writeFloatBE(value, 16 + 4 * i));
    return data;
}

module.exports = {profile, encode, BINS, localMatrix, multiply, IDENTITY};
