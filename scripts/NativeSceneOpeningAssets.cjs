const {localMatrix, multiply, IDENTITY} = require('./NativeSceneWindAssets.cjs');

// Keep the exported hinge names and GT fallback bindings aligned with
// NativeSceneModel.makeOpeningPivots.
const HINGES = ['Hinge_FL', 'Hinge_FR', 'Hinge_RL', 'Hinge_RR', 'Hinge_TRUNK'];
const GT_DOORS = ['02_car_LF_door', '04_car_RF_door', '03_car_LB_door', '05_car_RB_door'];
const GT_SIDES = [
    /(?:^|_)(?:lf|fl)(?:_|$)/, /(?:^|_)(?:rf|fr)(?:_|$)/,
    /(?:^|_)(?:lb|rl)(?:_|$)/, /(?:^|_)(?:rb|rr)(?:_|$)/
];
const GT_TRUNK = new Set([
    '06_car_trunk', '06_car_trunk_cfrp', '06_car_trunk_PHEV', '06_car_trunk_mirror',
    '06_car_trunk_mirror_GT', '06_car_trunk_plastic', '11_trunk_licence_map_c',
    '51_trunk_map_c', '54_trunk_glass', '57_trunk_plastic', '62_trunk_line_plastic',
    'Rear Headlight Center (Internals #1).001', '51_trunk_map_c_b', '64_rod_plastic',
    '52_trunk_inner_map_c'
]);
const ANGLES = [-.7, .7, -.7, .7, 1.05];

function emptyBounds() {
    return {minX: Infinity, minY: Infinity, minZ: Infinity, maxX: -Infinity, maxY: -Infinity, maxZ: -Infinity};
}

function include(box, x, y, z) {
    box.minX = Math.min(box.minX, x);
    box.minY = Math.min(box.minY, y);
    box.minZ = Math.min(box.minZ, z);
    box.maxX = Math.max(box.maxX, x);
    box.maxY = Math.max(box.maxY, y);
    box.maxZ = Math.max(box.maxZ, z);
}

// Match Filament's renderable AABB, including primitives excluded from the
// shadow caster set. Their local bounds are sufficient even with Draco.
function includeRenderable(json, node, world, box) {
    const local = emptyBounds();
    for (const primitive of json.meshes[node.mesh]?.primitives ?? []) {
        const positions = json.accessors[primitive.attributes.POSITION];
        if (!positions?.min || !positions.max) continue;
        include(local, ...positions.min);
        include(local, ...positions.max);
    }
    if (local.minX === Infinity) return;
    for (const x of [local.minX, local.maxX]) {
        for (const y of [local.minY, local.maxY]) {
            for (const z of [local.minZ, local.maxZ]) {
                include(box, world[0]*x + world[4]*y + world[8]*z + world[12],
                    world[1]*x + world[5]*y + world[9]*z + world[13],
                    world[2]*x + world[6]*y + world[10]*z + world[14]);
            }
        }
    }
}

function cross(a, b) {
    return [a[1]*b[2] - a[2]*b[1], a[2]*b[0] - a[0]*b[2], a[0]*b[1] - a[1]*b[0]];
}

function inverseHinge(frame) {
    const x = frame.slice(0, 3), y = frame.slice(4, 7), z = frame.slice(8, 11);
    const cofactors = [cross(y, z), cross(z, x), cross(x, y)];
    const determinant = x[0]*cofactors[0][0] + x[1]*cofactors[0][1] + x[2]*cofactors[0][2];
    if (!Number.isFinite(determinant) || determinant === 0) throw new Error('Invalid opening hinge transform');
    const inverse = IDENTITY.slice();
    for (let row = 0; row < 3; row++) {
        const [a, b, c] = cofactors[row].map(value => value / determinant);
        inverse[row] = a;
        inverse[row+4] = b;
        inverse[row+8] = c;
        inverse[row+12] = -(a*frame[12] + b*frame[13] + c*frame[14]);
    }
    return inverse;
}

function prepare({json}, body) {
    const nodes = new Map(), names = new Map();
    function visit(index, parent, transform) {
        const node = json.nodes[index];
        if (!node || nodes.has(index)) throw new Error('Invalid opening caster hierarchy');
        const world = multiply(transform, localMatrix(node));
        nodes.set(index, {parent, world, node});
        if (!names.has(node.name)) names.set(node.name, index);
        for (const child of node.children ?? []) visit(child, index, world);
    }
    for (const index of json.scenes[json.scene ?? 0].nodes) visit(index, null, IDENTITY);

    function below(index, roots) {
        for (; index != null; index = nodes.get(index).parent) {
            if (roots.has(index)) return true;
        }
        return false;
    }

    const motions = HINGES.map((name, panel) => {
        const hinge = names.get(name);
        const roots = new Set();
        const trunk = panel === 4, left = panel % 2 === 0;
        let frame;
        if (hinge !== undefined) {
            roots.add(hinge);
            frame = nodes.get(hinge).world.slice();
        } else {
            const box = emptyBounds();
            if (trunk) {
                for (const lid of GT_TRUNK) {
                    if (names.has(lid)) roots.add(names.get(lid));
                }
                for (const [index, entry] of nodes) {
                    if (below(index, roots)) includeRenderable(json, entry.node, entry.world, box);
                }
            } else if (names.has(GT_DOORS[panel])) {
                const anchor = nodes.get(names.get(GT_DOORS[panel]));
                includeRenderable(json, anchor.node, anchor.world, box);
                for (const [index, {node}] of nodes) {
                    const part = node.name?.toLowerCase();
                    if (node.mesh !== undefined && part?.includes('door') && GT_SIDES[panel].test(part)) roots.add(index);
                }
            }
            if (box.minX === Infinity) return null;
            frame = IDENTITY.slice();
            frame[12] = box.minX;
            frame[13] = trunk ? box.maxY : (box.minY + box.maxY) / 2;
            const inset = .01 / body.scale;
            frame[14] = trunk ? (box.minZ + box.maxZ) / 2 : left ? box.maxZ - inset : box.minZ + inset;
        }
        // Uniform body normalization commutes with local hinge rotation.
        for (let axis = 0; axis < 3; axis++) frame[12+axis] = (frame[12+axis] - body.origin[axis])*body.scale;
        return {frame, inverse: inverseHinge(frame), moves: body.triangles.map(({node}) => below(node, roots))};
    });

    function transform(panel, level) {
        const motion = motions[panel];
        if (!motion || level === 0) return null;
        const angle = ANGLES[panel]*level;
        const c = Math.cos(angle), s = Math.sin(angle);
        const rotation = panel === 4 ? [c,s,0,0, -s,c,0,0, 0,0,1,0, 0,0,0,1]
            : [c,0,-s,0, 0,1,0,0, s,0,c,0, 0,0,0,1];
        return {matrix: multiply(multiply(motion.frame, rotation), motion.inverse), moves: motion.moves};
    }

    return (panel, level) => {
        const movers = (Array.isArray(panel) ? panel : [panel])
            .map(index => transform(index, level)).filter(Boolean);
        const box = emptyBounds();
        const triangles = body.triangles.map((triangle, index) => {
            const source = triangle.world;
            let world = source;
            const motion = movers.find(entry => entry.moves[index]);
            if (motion) {
                const matrix = motion.matrix;
                world = new Float32Array(source.length);
                for (let i = 0; i < source.length; i += 3) {
                    const x = source[i], y = source[i+1], z = source[i+2];
                    world[i] = matrix[0]*x + matrix[4]*y + matrix[8]*z + matrix[12];
                    world[i+1] = matrix[1]*x + matrix[5]*y + matrix[9]*z + matrix[13];
                    world[i+2] = matrix[2]*x + matrix[6]*y + matrix[10]*z + matrix[14];
                }
            }
            for (let i = 0; i < world.length; i += 3) include(box, world[i], world[i+1], world[i+2]);
            return world === source ? triangle : {...triangle, world};
        });
        return {...box, triangles, height: box.maxY-box.minY, depth: box.maxZ-box.minZ};
    };
}

module.exports = {prepare,cross,inverseHinge};
