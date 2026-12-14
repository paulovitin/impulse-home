// Bake a unit quad in each support's local coordinates. The hatch then
// carries its own plate through the same transform as the black slab.
const {localMatrix,multiply,IDENTITY} = require('./NativeSceneWindAssets.cjs');
const {cross,inverseHinge} = require('./NativeSceneOpeningAssets.cjs');
const names = {
    hev: ['BuildingMesh-00085','BuildingMesh-00084'],
    gt: ['11_licence_map_c','11_trunk_licence_map_c']
};

function unit(v) {
    const length = Math.hypot(...v);
    if (!Number.isFinite(length) || length === 0) throw new Error('Invalid plate basis');
    return v.map(n => n/length);
}

function frame({xyz,normals},world,front) {
    const min = [Infinity,Infinity,Infinity], max = [-Infinity,-Infinity,-Infinity];
    const sum = [0,0,0];
    for (let i=0;i<xyz.length;i++) {
        const axis = i%3;
        min[axis] = Math.min(min[axis],xyz[i]);
        max[axis] = Math.max(max[axis],xyz[i]);
        if (normals) sum[axis] += normals[i];
    }
    const size = max.map((v,i) => v-min[i]);
    const width = Math.max(...size)*.94, thickness = Math.min(...size);
    if (Math.hypot(...sum) < .001) {
        sum.fill(0);
        sum[size.indexOf(thickness)] = 1;
    }
    // Front and rear face -X and +X respectively in both GLBs.
    let normal = unit(sum);
    const facing = world[0]*normal[0] + world[4]*normal[1] + world[8]*normal[2];
    if (front ? facing > 0 : facing < 0) normal = normal.map(n => -n);
    const up = inverseHinge(world).slice(4,7);
    const right = unit(cross(up,normal));
    const vertical = cross(normal,right);
    const center = max.map((v,i) => (v+min[i])/2 + normal[i]*(thickness*.5 + width*.008));
    return [...right.map(n => n*width),0,...vertical.map(n => n*width*130/400),0,
        ...normal,0,...center,1];
}

function plateFrames({json},trim,decode) {
    const frames = Buffer.alloc(128);
    function visit(index,parent) {
        const node = json.nodes[index];
        const world = multiply(parent,localMatrix(node));
        const side = names[trim].indexOf(node.name);
        if (side >= 0) {
            const primitives = json.meshes[node.mesh]?.primitives;
            if (primitives?.length === 1) {
                const matrix = frame(decode(primitives[0]),world,side === 0);
                if (!matrix.every(Number.isFinite)) throw new Error('Invalid plate transform');
                matrix.forEach((value,i) => frames.writeFloatBE(value,64*side+4*i));
            }
        }
        for (const child of node.children || []) visit(child,world);
    }
    for (const root of json.scenes[json.scene ?? 0].nodes) visit(root,IDENTITY);
    return frames;
}
module.exports = {plateFrames};
