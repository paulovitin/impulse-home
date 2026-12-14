// Bake the tyre fit in metres for the native wheel pivots.
const {localMatrix, multiply, IDENTITY} = require('./NativeSceneWindAssets.cjs');

const WHEELBASE_M = 2.738;
const STOCK_TREAD_M = .37055;
const INCH_M = .0254;
const EMPIRICAL_SIZE = 21 / 19;
const UNDERSHOOT = .965;
const FACE_BAND = .02;
const TYRE = /tire|tyre/i;
const RIM = /wheel|hub|tripo/i;
const BRAKE = /break.*disk|brakedisks/i;
const FLOOR = /^(?:floor|ground|backdrop)(?:\.\d+)?$/i;

const dot = (a, b) => a[0]*b[0] + a[1]*b[1] + a[2]*b[2];
const sub = (a, b) => [a[0]-b[0], a[1]-b[1], a[2]-b[2]];
const cross = (a, b) => [a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0]];
const unit = a => a.map(v => v / Math.hypot(...a));
const point = (m, x, y, z) => [
    m[0]*x + m[4]*y + m[8]*z + m[12],
    m[1]*x + m[5]*y + m[9]*z + m[13],
    m[2]*x + m[6]*y + m[10]*z + m[14]
];

function union(bounds) {
    const result = [[Infinity, Infinity, Infinity], [-Infinity, -Infinity, -Infinity]];
    for (const [min, max] of bounds) for (let axis = 0; axis < 3; axis++) {
        result[0][axis] = Math.min(result[0][axis], min[axis]);
        result[1][axis] = Math.max(result[1][axis], max[axis]);
    }
    return result;
}

function localBounds(xyz) {
    const result = [[Infinity, Infinity, Infinity], [-Infinity, -Infinity, -Infinity]];
    for (let i = 0; i < xyz.length; i++) {
        const axis = i % 3;
        result[0][axis] = Math.min(result[0][axis], xyz[i]);
        result[1][axis] = Math.max(result[1][axis], xyz[i]);
    }
    return result;
}

function transformedBounds(bounds, matrix) {
    const [lo, hi] = bounds;
    const points = [];
    for (const x of [lo[0], hi[0]]) for (const y of [lo[1], hi[1]]) for (const z of [lo[2], hi[2]]) {
        const p = point(matrix, x, y, z);
        points.push([p, p]);
    }
    return union(points);
}

// Match the browser loader's geometry sharing, including duplicate primitive
// definitions referring to the same decoded buffers.
function geometryKey(primitive) {
    const draco = primitive.extensions?.KHR_draco_mesh_compression;
    const attributes = draco ? draco.attributes : primitive.attributes;
    const key = Object.keys(attributes).sort().map(name => name + ':' + attributes[name]).join(';');
    return draco ? 'draco:' + draco.bufferView + ':' + draco.indices + ':' + key
        : primitive.indices + ':' + key + ':' + primitive.mode;
}

function collect(glb, decode) {
    const {json} = glb;
    const cache = new Map();
    const parts = [], body = [];
    function positions(primitive) {
        if (!cache.has(primitive)) {
            const data = decode(primitive);
            const xyz = data?.xyz || data;
            if (!xyz?.length || xyz.length % 3) throw new Error('Missing tyre primitive positions');
            cache.set(primitive, xyz);
        }
        return cache.get(primitive);
    }
    function visit(index, parent, wheelGroup = false) {
        const node = json.nodes[index];
        const matrix = multiply(parent, localMatrix(node));
        const grouped = wheelGroup || /^Wheel\s+#/i.test(node.name || '');
        if (node.mesh !== undefined) for (const [primitiveIndex, primitive] of json.meshes[node.mesh].primitives.entries()) {
            if (primitive.attributes?.POSITION === undefined) continue;
            const material = json.materials?.[primitive.material]?.name || '';
            const name = node.name || '';
            if (FLOOR.test(material) || FLOOR.test(name)) continue;
            const accessor = json.accessors?.[primitive.attributes.POSITION];
            const bounds = transformedBounds(accessor?.min && accessor?.max
                ? [accessor.min, accessor.max] : localBounds(positions(primitive)), matrix);
            body.push(bounds);
            const tyre = TYRE.test(material);
            const brake = BRAKE.test(name);
            const rim = RIM.test(material) && !tyre && !brake;
            if (tyre || brake || rim) {
                const center = bounds[0].map((lo, axis) => (lo + bounds[1][axis]) / 2);
                parts.push({meshIndex: node.mesh, primitiveIndex, primitive,
                    geometry: tyre ? geometryKey(primitive) : null,
                    matrix, parent, bounds, center, tyre, brake, grouped});
            }
        }
        for (const child of node.children || []) visit(child, matrix, grouped);
    }
    for (const root of json.scenes[json.scene ?? 0].nodes) visit(root, IDENTITY);
    return {parts, bounds: union(body), positions};
}

// Jacobi diagonalization of the symmetric covariance matrix.
function eigen(matrix) {
    const basis = [[1,0,0],[0,1,0],[0,0,1]];
    for (let i = 0; i < 60; i++) {
        let p = 0, q = 1;
        if (Math.abs(matrix[0][2]) > Math.abs(matrix[p][q])) q = 2;
        if (Math.abs(matrix[1][2]) > Math.abs(matrix[p][q])) { p = 1; q = 2; }
        if (Math.abs(matrix[p][q]) < 1e-9) break;
        const angle = .5 * Math.atan2(2 * matrix[p][q], matrix[q][q] - matrix[p][p]);
        const c = Math.cos(angle), s = Math.sin(angle);
        for (let j = 0; j < 3; j++) {
            const a = matrix[j][p], b = matrix[j][q];
            matrix[j][p] = c*a - s*b; matrix[j][q] = s*a + c*b;
        }
        for (let j = 0; j < 3; j++) {
            const a = matrix[p][j], b = matrix[q][j];
            matrix[p][j] = c*a - s*b; matrix[q][j] = s*a + c*b;
        }
        for (let j = 0; j < 3; j++) {
            const a = basis[j][p], b = basis[j][q];
            basis[j][p] = c*a - s*b; basis[j][q] = s*a + c*b;
        }
    }
    const order = [0,1,2].sort((a,b) => matrix[a][a] - matrix[b][b]);
    return {values: order.map(i => matrix[i][i]), axis: unit(basis.map(row => row[order[0]]))};
}

function estimateAxle(parts, sample) {
    let best, fallback;
    for (const part of parts) {
        const points = sample(part, 3000);
        const center = [0,0,0];
        for (const p of points) for (let i = 0; i < 3; i++) center[i] += p[i] / points.length;
        const covariance = [[0,0,0],[0,0,0],[0,0,0]];
        for (const p of points) {
            const d = sub(p, center);
            for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) covariance[i][j] += d[i]*d[j];
        }
        const {values:[small, mid, big], axis} = eigen(covariance);
        const item = {center, axis, count: points.length, score: mid * Math.sqrt(points.length)};
        if (!fallback || item.count > fallback.count) fallback = item;
        if (big < 1.6 * mid && mid > 3 * Math.max(small, 1e-6) && (!best || item.score > best.score)) best = item;
    }
    const {center, axis} = best || fallback;
    // The web axle points toward the car's right (negative Z in these models).
    return {center, axis: axis[2] > 0 ? axis.map(value => -value) : axis};
}

function solve(rows) {
    for (let col = 0; col < 3; col++) {
        let pivot = col;
        for (let i = col + 1; i < 3; i++) if (Math.abs(rows[i][col]) > Math.abs(rows[pivot][col])) pivot = i;
        if (Math.abs(rows[pivot][col]) < 1e-12) return null;
        [rows[col], rows[pivot]] = [rows[pivot], rows[col]];
        for (let row = 0; row < 3; row++) if (row !== col) {
            const ratio = rows[row][col] / rows[col][col];
            for (let i = col; i < 4; i++) rows[row][i] -= ratio * rows[col][i];
        }
    }
    return rows.map((row, i) => row[3] / row[i]);
}

function fitInPlane(parts, seed, axis, sample) {
    const reference = Math.abs(axis[0]) > .9 ? [0,1,0] : [1,0,0];
    const u = unit(reference.map((v,i) => v - axis[i] * dot(reference, axis)));
    const w = unit(cross(axis,u));
    const project = p => {
        const d = sub(p, seed);
        return [dot(d,u), dot(d,w)];
    };
    function world(x, y) {return seed.map((v,i) => v + x*u[i] + y*w[i]);}

    // The tread is the clean circle. Iterate because the band is radial from the current centre.
    const tread = parts.flatMap(part => sample(part, 6000).map(project));
    let cx = 0, cy = 0, radius = 0;
    if (tread.length >= 400) for (let pass = 0; pass < 10; pass++) {
        let max = 0, xx = 0, yy = 0, xy = 0, x = 0, y = 0, vx = 0, vy = 0, r = 0, n = 0;
        for (const p of tread) max = Math.max(max, Math.hypot(p[0]-cx, p[1]-cy));
        for (const p of tread) {
            const d = Math.hypot(p[0]-cx, p[1]-cy);
            if (d <= max * .97 || d < 1e-9) continue;
            const cos = (p[0]-cx)/d, sin = (p[1]-cy)/d;
            xx += cos*cos; yy += sin*sin; xy += cos*sin; x += cos; y += sin;
            vx += d*cos; vy += d*sin; r += d; n++;
        }
        if (n < 50) break;
        const change = solve([[xx,xy,x,vx],[xy,yy,y,vy],[x,y,n,r]]);
        if (!change) break;
        cx += change[0]; cy += change[1]; radius = change[2];
        if (Math.hypot(change[0],change[1]) < 1e-5) break;
    }
    if (!(radius > 1e-4) || Math.hypot(cx,cy) > radius * .33) cx = cy = 0;
    const centers = new Map();
    for (const part of parts) {
        const points = sample(part, 3000);
        if (points.length < 30) continue;
        let xx = 0, yy = 0, xy = 0, x = 0, y = 0, xr = 0, yr = 0, r = 0;
        for (const p of points) {
            const [a,b] = project(p);
            const sq = a*a+b*b;
            xx+=a*a; yy+=b*b; xy+=a*b; x+=a; y+=b; xr+=a*sq; yr+=b*sq; r+=sq;
        }
        const fit = solve([[xx,xy,x,xr],[xy,yy,y,yr],[x,y,points.length,r]]);
        if (fit && fit[2] + (fit[0]*fit[0]+fit[1]*fit[1])/4 > 1e-8
                && Math.hypot(fit[0]/2-cx,fit[1]/2-cy) <= .012) {
            centers.set(part, world(fit[0]/2,fit[1]/2));
        }
    }
    const cluster = world(cx,cy);
    const rim = [0,0,0];
    let weight = 0;
    for (const [part, fit] of centers) if (!part.tyre) {
        weight += part.xyz.length;
        for (let i = 0; i < 3; i++) rim[i] += fit[i] * part.xyz.length;
    }
    for (const part of parts) if (!centers.has(part)) {
        centers.set(part, part.tyre || !weight ? cluster : rim.map(value => value / weight));
    }
    return centers;
}

function deformer(part, pivot, axis, scale) {
    const m = part.matrix;
    const columns = [[m[0],m[1],m[2]],[m[4],m[5],m[6]],[m[8],m[9],m[10]]];
    const inverseRows = columns.map((_,i) => cross(columns[(i+1)%3],columns[(i+2)%3]));
    const det = dot(columns[0], inverseRows[0]);
    if (Math.abs(det) < 1e-12) throw new Error('Singular tyre transform');
    const toLocal = value => inverseRows.map(row => dot(row,value) / det);
    const localPivot = toLocal(pivot.map((v,i) => v / scale - m[12+i]));
    const localAxis = unit(toLocal(axis));
    const {xyz} = part;
    const data = new Float64Array(xyz.length / 3 * 4);
    let bore = Infinity, tread = 0;
    for (let i = 0, j = 0; i < xyz.length; i += 3, j += 4) {
        const a = xyz[i]-localPivot[0], b = xyz[i+1]-localPivot[1], c = xyz[i+2]-localPivot[2];
        const axial = a*localAxis[0] + b*localAxis[1] + c*localAxis[2];
        const x = a-axial*localAxis[0], y = b-axial*localAxis[1], z = c-axial*localAxis[2];
        const r = Math.hypot(x,y,z);
        data[j] = x; data[j+1] = y; data[j+2] = z; data[j+3] = r;
        bore = Math.min(bore,r); tread = Math.max(tread,r);
    }
    const blendWidth = (tread-bore)*.35;
    for (let j = 3; j < data.length; j += 4) {
        const r = data[j];
        const t = blendWidth > 0 ? Math.min(1, Math.max(0, (r-bore)/blendWidth)) : 0;
        data[j] = r > 1e-6 ? 1-t*t*(3-2*t) : 0;
    }
    const gain = (target, parentScale) => target != null && bore > 1e-9 ? target / parentScale / bore - 1 : 0;
    function visit(matrix, target, parentScale, callback) {
        const weight = gain(target, parentScale);
        for (let i = 0, j = 0; i < xyz.length; i += 3, j += 4) {
            const local = weight * data[j+3];
            const x = local ? Math.fround(xyz[i]+local*data[j]) : xyz[i];
            const y = local ? Math.fround(xyz[i+1]+local*data[j+1]) : xyz[i+1];
            const z = local ? Math.fround(xyz[i+2]+local*data[j+2]) : xyz[i+2];
            callback(point(matrix,x,y,z).map(value => value * scale));
        }
    }
    function deltas(weight) {
        const result = new Float32Array(xyz.length);
        for (let i = 0, j = 0; i < result.length; i += 3, j += 4) {
            const local = weight * data[j+3];
            result[i] = local*data[j];
            result[i+1] = local*data[j+1];
            result[i+2] = local*data[j+2];
        }
        return result;
    }
    return {bore, gain, visit, deltas};
}

/** Same wheelbase conversion as NativeSceneModel. fitScale affects only the final tyre fit. */
function tyreProfile(glb, decode, fitScale = 1) {
    return measureTyres(glb, decode, fitScale, false);
}

/**
 * Local float32 POSITION deltas and stock/19/20/21/22 weights, indexed by the original GLB mesh and primitive.
 * Keep the authored positions at zero weights. Each mesh's weights apply to every primitive in that mesh.
 * Consume the returned arrays at build time, while the decoder's vertex order is available.
 */
function tyreMorphs(glb, decode, fitScale = 1) {
    return measureTyres(glb, decode, fitScale, true);
}

function measureTyres(glb, decode, fitScale, bakeMorphs) {
    const {parts, bounds, positions} = collect(glb, decode);
    const tyres = parts.filter(part => part.tyre);
    if (!tyres.length) throw new Error('Missing stock tyres');
    const tyreBounds = union(tyres.map(part => part.bounds));
    const midX = (tyreBounds[0][0]+tyreBounds[1][0])/2, midZ = (tyreBounds[0][2]+tyreBounds[1][2])/2;
    const corner = part => (part.center[0] < midX ? 0 : 2) + (part.center[2] >= midZ ? 0 : 1);
    const centers = [0,1,2,3].map(i => {
        const [min,max] = union(tyres.filter(part => corner(part) === i).map(part => part.bounds));
        return (min[0]+max[0])/2;
    });
    const unitsPerMeter = ((centers[2]+centers[3])-(centers[0]+centers[1])) / (2 * WHEELBASE_M);
    const scale = 5 / Math.max(...bounds[1].map((v,i) => v-bounds[0][i]));
    if (!(unitsPerMeter > 0) || !Number.isFinite(scale)) throw new Error('Cannot measure stock wheelbase');
    // GT native collection groups its tyre primitives without the placeholder rim.
    const nativeGt = tyres.some(part => part.grouped);
    function sample(part, limit) {
        const out = [];
        const step = Math.max(1, Math.floor(part.xyz.length / 3 / limit)) * 3;
        for (let i = 0; i < part.xyz.length; i += step) {
            out.push(point(part.matrix,part.xyz[i],part.xyz[i+1],part.xyz[i+2]).map(value => value * scale));
        }
        return out;
    }
    const deformation = new Map();
    function prepareWheel(index) {
        const wheel = parts.filter(part => corner(part) === index && !part.brake && (!nativeGt || part.tyre));
        if (!wheel.length) throw new Error('Missing stock wheel at corner ' + index);
        for (const part of wheel) part.xyz = positions(part.primitive);
        const {center, axis} = estimateAxle(wheel, sample);
        const pivots = fitInPlane(wheel,center,axis,sample);
        // FL, FR, RL, RR is the browser's first-instance order for shared geometry.
        for (const part of wheel) if (part.tyre && !deformation.has(part.geometry)) {
            deformation.set(part.geometry,deformer(part,pivots.get(part),axis,scale));
        }
        return {wheel, axis, pivots};
    }
    const {wheel, axis, pivots} = prepareWheel(0);
    const pivot = pivots.get(wheel[0]);
    const outward = axis.map(value => -value);
    const parentScale = Math.hypot(...wheel[0].parent.slice(0,3)) * scale;
    const tyresAtFrontLeft = wheel.filter(part => part.tyre);
    function measure(target) {
        let outer = -Infinity, inner = Infinity, tread = 0;
        const axial = [], radial = [];
        for (const part of tyresAtFrontLeft) deformation.get(part.geometry).visit(part.matrix,target,parentScale,p => {
            const d = sub(p,pivot);
            const a = dot(d,outward);
            const r = Math.hypot(d[0]-a*outward[0],d[1]-a*outward[1],d[2]-a*outward[2]);
            outer = Math.max(outer,a); inner = Math.min(inner,a); tread = Math.max(tread,r);
            if (target != null) { axial.push(a); radial.push(r); }
        });
        const band = radial.filter((_,i) => axial[i] > outer-FACE_BAND).sort((a,b) => a-b);
        return {outer, halfSpan:(outer-inner)/2, tread, target, bore: band[Math.floor(band.length*.12)] || 0};
    }
    function deform(target) {
        const first = measure(target);
        if (first.bore <= 1e-6 || Math.abs(first.bore-target) <= target*.01) return first;
        return measure(target * target / first.bore);
    }
    const tread = measure(null).tread;
    if (!(tread > 1e-6)) throw new Error('Missing front-left tyre tread');
    const calibratedMetersPerWorldUnit = STOCK_TREAD_M / tread / EMPIRICAL_SIZE;
    const toWorld = inches => inches * INCH_M / 2 / calibratedMetersPerWorldUnit;
    const cap = inches => {
        const target = toWorld(inches);
        const {bore} = deform(target);
        return Math.min(target,bore > 0 ? bore*.99 : Infinity);
    };
    const first = cap(19), last = cap(22), step = (last-first)/3;
    const worldRadii = [first+step, first+2*step, last, last+step];
    let brakeOuter = -Infinity;
    for (const part of parts) if (part.brake && corner(part) === 0) {
        part.xyz = positions(part.primitive);
        for (const p of sample(part, Infinity)) brakeOuter = Math.max(brakeOuter,dot(sub(p,pivot),outward));
    }
    if (!Number.isFinite(brakeOuter)) throw new Error('Missing front-left brake geometry');
    const worldToMeters = 1 / (unitsPerMeter * scale);
    const fit = Number.isFinite(fitScale) && fitScale > 0 ? fitScale : 1;
    const faces = worldRadii.map(radius => deform(radius * fit * UNDERSHOOT));
    const profile = {
        caliper: brakeOuter * worldToMeters,
        radii: worldRadii.map(radius => radius * worldToMeters),
        outerFaces: faces.map(face => face.outer * worldToMeters),
        halfSpans: faces.map(face => face.halfSpan * worldToMeters)
    };
    if (!bakeMorphs) return profile;
    for (let i = 1; i < 4; i++) {
        // Many assets only contain two tyre primitives reused by every corner.
        if (tyres.some(part => corner(part) === i && !deformation.has(part.geometry))) prepareWheel(i);
    }
    return {profile, ...bakeMeshes(glb, tyres, deformation, parentScale, faces.map(face => face.target))};
}

function bakeMeshes({json}, tyres, deformation, parentScale, correctedTargets) {
    const byMesh = new Map();
    for (const tyre of tyres) {
        if (!byMesh.has(tyre.meshIndex)) byMesh.set(tyre.meshIndex, new Map());
        const shape = deformation.get(tyre.geometry);
        if (!shape) throw new Error('Missing tyre deformation for the matched primitive');
        byMesh.get(tyre.meshIndex).set(tyre.primitiveIndex, shape);
    }

    // All nodes share two weights. For fixed pivot, bore, and radial bands, displacement
    // is affine in the corrected target radius. Endpoints span intermediate diameters.
    const low = Math.min(...correctedTargets), high = Math.max(...correctedTargets);
    if (!Number.isFinite(low) || !Number.isFinite(high) || high <= low) {
        throw new Error('Tyre diameters did not give two distinct deformation radii');
    }
    const fractions = correctedTargets.map(value => (value-low)/(high-low));
    const targets = [];
    for (const [meshIndex, byPrimitive] of byMesh) {
        const mesh = json.meshes[meshIndex];
        if (mesh.weights?.length || mesh.primitives.some(p => p.targets?.length)) {
            throw new Error('Unexpected existing morph targets in tyre');
        }
        const primitives = mesh.primitives.map((_,i) => {
            const shape = byPrimitive.get(i);
            if (!shape || !(shape.bore > 1e-9)) throw new Error('Missing tyre primitive or invalid bore');
            return [low,high].map(radius => shape.deltas(shape.gain(radius,parentScale)));
        });
        targets.push({meshIndex,primitives});
    }
    return {fractions,targets};
}

module.exports = {tyreProfile, tyreMorphs};
