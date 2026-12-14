import assert from 'node:assert/strict';
import { closeSync, fstatSync, openSync, readFileSync, readSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const modelSource = readFileSync(new URL(
  '../app/src/main/java/com/havalh6/viewer/NativeSceneModel.java', import.meta.url), 'utf8');
const assets = process.env.VIEWER_ASSETS_DIR
  ?? fileURLToPath(new URL('../assets/', import.meta.url));

function readGlbJson(file) {
  const descriptor = openSync(file, 'r');
  try {
    const header = Buffer.alloc(20);
    assert.equal(readSync(descriptor, header), header.length, `${file} has a GLB header`);
    assert.equal(header.toString('ascii', 0, 4), 'glTF', `${file} has GLB magic`);
    assert.equal(header.readUInt32LE(4), 2, `${file} uses GLB version 2`);
    assert.equal(header.readUInt32LE(8), fstatSync(descriptor).size, `${file} is complete`);
    assert.equal(header.toString('ascii', 16, 20), 'JSON', `${file} starts with a JSON chunk`);
    const length = header.readUInt32LE(12);
    assert.ok(length > 0 && length <= header.readUInt32LE(8) - header.length, 'valid JSON chunk length');
    const json = Buffer.alloc(length);
    assert.equal(readSync(descriptor, json), length, `${file} has complete JSON data`);
    return JSON.parse(json);
  } finally {
    closeSync(descriptor);
  }
}

const captures = (source, pattern) => {
  const match = source.match(pattern);
  assert.ok(match, `opening binding missing from source: ${pattern}`);
  return match.slice(1);
};
const strings = (source) => [...source.matchAll(/"([^"]+)"/g)].map((m) => m[1]);
const list = (source, name) =>
  strings(captures(source, new RegExp(`\\b${name}\\s*=\\s*\\{([\\s\\S]*?)\\}\\s*;`))[0]);

function modelGraph(json, model) {
  const indexByName = new Map();
  const parents = new Map();
  const scene = json.scenes[json.scene ?? 0];
  function visit(index, parent) {
    const node = json.nodes[index];
    assert.ok(node && !parents.has(index), `${model} has a valid active scene tree`);
    parents.set(index, parent);
    const indices = indexByName.get(node.name) ?? [];
    indices.push(index);
    indexByName.set(node.name, indices);
    for (const child of node.children ?? []) visit(child, index);
  }
  for (const index of scene.nodes) visit(index, null);

  function named(name, role, optional = false) {
    const indices = indexByName.get(name) ?? [];
    if (optional && indices.length === 0) return undefined;
    assert.equal(indices.length, 1, `${model} ${role} resolves the case-sensitive node "${name}"`);
    return indices[0];
  }
  function mesh(name, role, material) {
    const index = named(name, role);
    const primitives = json.meshes[json.nodes[index].mesh]?.primitives ?? [];
    assert.ok(primitives.some((p) => {
      const position = json.accessors[p.attributes.POSITION];
      return position?.count >= 3 && position.min?.every(Number.isFinite) && position.max?.every(Number.isFinite);
    }), `${model} ${role} "${name}" has renderable geometry with position bounds`);
    if (material) {
      assert.ok(primitives.some((p) => json.materials[p.material]?.name === material),
        `${model} ${role} "${name}" uses ${material}`);
    }
    return index;
  }
  function within(child, ancestor) {
    for (let current = parents.get(child); current != null; current = parents.get(current)) {
      if (current === ancestor) return true;
    }
    return false;
  }
  return { named, mesh, within };
}

const gt = modelGraph(readGlbJson(resolve(assets, 'haval-h6-gt-lite.glb')), 'GT');
const hev = modelGraph(readGlbJson(resolve(assets, 'haval-h6-hev-lite.glb')), 'HEV');
const expectedDoors = {"FL": "02_car_lf_door", "FR": "04_car_rf_door", "RL": "03_car_lb_door", "RR": "05_car_rb_door"};
const expectedRoof = ["15_car_top_glass", "15_car_top_glass_2"];
const expectedTrunk = [
  "06_car_trunk",
  "06_car_trunk_PHEV",
  "06_car_trunk_cfrp",
  "06_car_trunk_mirror",
  "06_car_trunk_mirror_GT",
  "06_car_trunk_plastic",
  "11_trunk_licence_map_c",
  "51_trunk_map_c",
  "51_trunk_map_c_b",
  "52_trunk_inner_map_c",
  "54_trunk_glass",
  "57_trunk_plastic",
  "62_trunk_line_plastic",
  "64_rod_plastic",
  "Rear_Headlight_Center_(Internals_#1)001"
];
// Three.js uses underscores for whitespace and strips characters reserved for animation tracks.
const threeName = (name) => name.replace(/\s/g, '_').replace(/[\[\].:/]/g, '');

function checkOpenings(source) {
  const corners = list(source, 'CORNERS');
  assert.deepEqual(corners, ['FL', 'FR', 'RL', 'RR']);
  const doors = list(source, 'GT_DOORS');
  const gtWindows = list(source, 'GT_WINDOWS');
  const hevWindows = list(source, 'HEV_WINDOWS');
  for (const names of [doors, gtWindows, hevWindows]) {
    assert.equal(names.length, corners.length, 'one anchor per corner');
    assert.equal(new Set(names).size, corners.length, 'each corner has a distinct anchor');
  }
  const [hingePrefix] = captures(source, /\bdoor\s*=\s*find\("([^"]+)"\s*\+\s*CORNERS\[i\]\)/);
  assert.match(source, /\banchor\s*=\s*find\(GT_DOORS\[i\]\)/, 'the generated GT hinge uses the door anchor');
  assert.match(source, /\bpane\s*=\s*find\(\(gt\s*\?\s*GT_WINDOWS\s*:\s*HEV_WINDOWS\)\[i\]\)/,
    'window motion uses the corresponding trim and corner anchor');
  const [doorPart] = captures(source,
    /part\.name\.contains\("([^"]+)"\)\s*&&\s*GT_SIDES\[i\]\.matcher\(part\.name\)\.find\(\)/);
  const gtSides = list(source, 'GT_SIDES').map((pattern) => new RegExp(pattern));
  assert.equal(gtSides.length, corners.length);
  const gtMirrors = captures(source,
    /\?\s*new String\[\]\s*\{i\s*==\s*0\s*\?\s*"([^"]+)"\s*:\s*"([^"]+)"\s*\}/);
  const hevMirrors = [...captures(source, /\bHEV_MIRROR\s*=\s*\{([\s\S]*?)\}\s*;/)[0]
    .matchAll(/\{([^}]+)\}/g)].map((row) => strings(row[1]));
  assert.equal(hevMirrors.length, 2);
  const mirrorMaterials = ['Plastic Black', 'Body', 'Mirror'];

  for (const [i, corner] of corners.entries()) {
    const hingeName = hingePrefix + corner;
    const hevHinge = hev.named(hingeName, `${corner} hinge`);
    const hevGlass = hev.mesh(hevWindows[i], `${corner} window`, 'Car glass');
    assert.ok(hev.within(hevGlass, hevHinge), `HEV ${corner} window is below its own door hinge`);
    const anchor = gt.mesh(doors[i], `${corner} door anchor`, 'Body');
    assert.equal(doors[i].toLowerCase(), expectedDoors[corner], `GT ${corner} pivots around the outer door skin`);
    const glass = gt.mesh(gtWindows[i], `${corner} window`, 'Car glass');
    const gtHinge = gt.named(hingeName, `${corner} hinge`, true);
    for (const [name, node] of [[doors[i], anchor], [gtWindows[i], glass], ...(i < 2
      ? [[gtMirrors[i], gt.mesh(gtMirrors[i], `${corner} mirror`, 'Mirror')]] : [])]) {
      if (gtHinge !== undefined) {
        assert.ok(gt.within(node, gtHinge), `GT ${corner} hinge carries "${name}"`);
      } else {
        const normalized = name.toLowerCase();
        assert.ok(normalized.includes(doorPart) && gtSides[i].test(normalized)
          && gtSides.filter((side) => side.test(normalized)).length === 1,
          `GT ${corner} generated hinge carries "${name}"`);
      }
    }
    if (i < 2) {
      assert.equal(new Set(hevMirrors[i]).size, mirrorMaterials.length);
      for (const [part, name] of hevMirrors[i].entries()) {
        const component = hev.mesh(name, `${corner} mirror`, mirrorMaterials[part]);
        assert.ok(hev.within(component, hevHinge), `HEV ${corner} mirror is below its own door hinge`);
      }
    }
  }

  const front = captures(source, /\bfrontRoof\s*=\s*find\(gt\s*\?\s*"([^"]+)"\s*:\s*"([^"]+)"\)/);
  const rear = captures(source, /\brearRoof\s*=\s*find\(gt\s*\?\s*"([^"]+)"\s*:\s*"([^"]+)"\)/);
  for (const [i, graph] of [gt, hev].entries()) {
    const sliding = graph.mesh(front[i], 'sliding roof pane', 'Car glass');
    const fixed = graph.mesh(rear[i], 'fixed roof pane', 'Car glass');
    assert.notEqual(sliding, fixed, 'roof opening and curtain use both roof panes');
  }
  assert.deepEqual([front[0], rear[0]], expectedRoof, 'GT roof moves the front pane in the GT profile');
  assert.deepEqual([front[1], rear[1]], ['Sunroof_Front', 'Sunroof_Back'], 'HEV roof moves its front pane');

  const trunkName = captures(source, /\btrunk\s*=\s*find\("([^"]+)"\)/)[0];
  const [gtPlate, hevPlate] = captures(source,
    /\brearPlate\s*=\s*plate\(gt\s*\?\s*"([^"]+)"\s*:\s*"([^"]+)"/);
  assert.ok(hev.within(hev.mesh(hevPlate, 'rear plate anchor'), hev.named(trunkName, 'tailgate hinge')),
    'HEV tailgate hinge carries the rear plate');
  const lid = list(source, 'GT_TRUNK');
  const gtTrunk = gt.named(trunkName, 'tailgate hinge', true);
  for (const name of lid) {
    const member = gt.mesh(name, 'tailgate member');
    if (gtTrunk !== undefined) assert.ok(gt.within(member, gtTrunk), `GT tailgate hinge carries "${name}"`);
  }
  assert.ok(lid.includes(gtPlate), 'GT tailgate member list includes the rear plate anchor');
  assert.deepEqual(lid.map(threeName).sort(), expectedTrunk, 'GT tailgate member list');
}

checkOpenings(modelSource);
for (const [from, to, failure] of [
  ['02_car_LF_door', '02_car_lf_door', /GT FL door anchor resolves/],
  ['02_car_LF_door', '29_LF_door_metal_discoloration', /GT FL pivots around the outer door skin/],
  ['Rear Headlight Center (Internals #1).001', 'Rear_Headlight_Center_(Internals_#1)001', /GT tailgate member resolves/],
  ['Window__FR', 'Window_Rear', /HEV FR window is below its own door hinge/],
  ['31_LF_door_mirror', '42_RF_door_mirror', /GT FL generated hinge carries/],
  ['Sunroof_Back', 'Sunroof_Front', /roof opening and curtain use both roof panes/],
]) {
  assert.ok(modelSource.includes(from), `negative control source exists for "${from}"`);
  assert.throws(() => checkOpenings(modelSource.replace(from, to)), failure);
}
console.log('Native opening anchors match both GLB scene trees, including door membership, glass, mirrors, roof and tailgate');
