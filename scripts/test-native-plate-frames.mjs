import assert from 'node:assert/strict';
import {existsSync,readFileSync} from 'node:fs';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import vm from 'node:vm';
import {plateFrames} from './NativeScenePlateAssets.cjs';
import {readGlb,decodePrimitive,loadDecoder} from './NativeSceneFogAssets.cjs';

// Use the actual legacy installer as the independent reference for orientation,
// center, street-facing side, aspect ratio and all four corners.
const root = fileURLToPath(new URL('../',import.meta.url));
const web = readFileSync(join(root,'index.html'),'utf8');
const context = {document:{createElement:() => ({})},console};
vm.runInNewContext(readFileSync(join(root,'vendor/three/build/three.min.js'),'utf8'),context);
const THREE = context.THREE;
const names = web.slice(web.indexOf('const H6_PLATE_PLACEHOLDERS ='),web.indexOf('/** Brazil\'s Mercosul layout'));
const method = web.slice(web.indexOf('  _installLicensePlates(obj, profile) {'),web.indexOf('  _licensePlateMeshes() {'));
const install = vm.runInNewContext(names+'\n({'+method+'})._installLicensePlates',context);

function verify(glb,trim,decode) {
    const {json} = glb;
    const frames = plateFrames(glb,trim,decode);
    const hosts = vm.runInNewContext('H6_PLATE_PLACEHOLDERS.'+trim,context);
    const tree = new THREE.Group();
    function add(index,parent) {
        const node = json.nodes[index];
        let object = new THREE.Group();
        if (Object.values(hosts).includes(node.name)) {
            const {xyz,normals} = decode(json.meshes[node.mesh].primitives[0]);
            const geo = new THREE.BufferGeometry();
            geo.setAttribute('position',new THREE.Float32BufferAttribute(xyz,3));
            if (normals) geo.setAttribute('normal',new THREE.Float32BufferAttribute(normals,3));
            object = new THREE.Mesh(geo);
        }
        object.name = node.name;
        if (node.matrix) object.applyMatrix4(new THREE.Matrix4().fromArray(node.matrix));
        if (node.translation) object.position.fromArray(node.translation);
        if (node.rotation) object.quaternion.fromArray(node.rotation);
        if (node.scale) object.scale.fromArray(node.scale);
        parent.add(object);
        for (const child of node.children || []) add(child,object);
    }
    for (const id of json.scenes[json.scene ?? 0].nodes) add(id,tree);
    install.call({THREE,state:{plateText:''},_paintLicensePlate(){},_syncLicensePlateVisibility(){}},tree,{key:trim});
    tree.updateMatrixWorld(true);
    for (const [side,key] of ['front','rear'].entries()) {
        const message = trim+' '+key;
        const plate = tree.getObjectByName('h6-plate-'+key);
        assert.ok(plate,message);
        const matrix = new THREE.Matrix4().fromArray(Array.from({length:16},(_,i) => frames.readFloatBE(side*64+4*i)));
        const world = plate.parent.matrixWorld.clone().multiply(matrix);
        const normal = new THREE.Vector3(0,0,1).transformDirection(world);
        assert.ok((side ? normal.x : -normal.x) > .9,message+' facing');
        assert.ok(new THREE.Vector3(0,1,0).transformDirection(world).y > .9,message+' up');
        const corners = plate.geometry.attributes.position;
        for (let i=0;i<4;i++) {
            const vertex = new THREE.Vector3().fromBufferAttribute(corners,i);
            const expected = vertex.clone().applyMatrix4(plate.matrixWorld);
            const actual = new THREE.Vector3(.5*Math.sign(vertex.x),.5*Math.sign(vertex.y),0).applyMatrix4(world);
            assert.ok(expected.distanceTo(actual)<1e-6,message+' corner '+i);
        }
        const center = new THREE.Vector3().setFromMatrixPosition(world);
        const support = plate.parent.geometry.attributes.position;
        let clearance = Infinity;
        for (let i=0;i<support.count;i++) {
            const point = new THREE.Vector3().fromBufferAttribute(support,i).applyMatrix4(plate.parent.matrixWorld);
            clearance = Math.min(clearance,center.clone().sub(point).dot(normal));
        }
        if (process.env.PLATE_REPORT) console.log(message,normal.toArray(),center.toArray(),clearance);
        assert.ok(clearance > 0,message+' intersects its support');
    }
}

// Public checkout: reversed normals, a missing NORMAL, and a parent transform.
// The two slabs are vertical before their parent tilts them.
const sample = {
    xyz:[0,-.08,-.25, 0,.08,-.25, 0,.08,.25, 0,-.08,.25],
    normals:[1,0,0, 1,0,0, 1,0,0, 1,0,0]
};
const fixture = {json:{
    scenes:[{nodes:[0]}],
    nodes:[{children:[1,2],rotation:[0,0,Math.sin(.08),Math.cos(.08)],scale:[1.1,1.1,1.1]},
        {name:'BuildingMesh-00085',mesh:0,translation:[-2,0,0]},
        {name:'BuildingMesh-00084',mesh:1,translation:[2,0,0]}],
    meshes:[{primitives:[sample]},{primitives:[{xyz:sample.xyz}]}]
}};
verify(fixture,'hev',p => p);

const assets = process.env.VIEWER_ASSETS_DIR || join(root,'assets');
for (const trim of ['hev','gt']) {
    const path = join(assets,'haval-h6-'+trim+'-lite.glb');
    if (!existsSync(path)) continue;
    const glb = readGlb(path);
    const draco = glb.json.extensionsUsed?.includes('KHR_draco_mesh_compression') ? await loadDecoder() : null;
    verify(glb,trim,p => decodePrimitive(draco,glb,p,false,true));
}
