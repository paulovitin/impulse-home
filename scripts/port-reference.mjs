#!/usr/bin/env node
// Side by side: the web launcher (1.0.3) and the native one (1.0.4), surface by surface,
// grouped by the part of the port plan that owns it. A reference to review a part against.
//
//   node scripts/port-reference.mjs --before <1.0.3 pngs> --after <1.0.4 pngs> --out <dir>
//
// <1.0.3 pngs>: scripts/snapshot-readability.mjs --out <dir> on the 1.0.3 tree.
// <1.0.4 pngs>: the preview's `portref` instrumentation scenario (NativeCatalogSnapshots),
//   pulled from the emulator's files/port-reference folder.
// The output is index.html with the images beside it, in a/ (1.0.3) and b/ (1.0.4).
// Both sides use demo signals, so numbers and graphs differ run to run: compare layout,
// content and type, not pixels. Native board cells have their own proportions.

import fs from 'node:fs';
import path from 'node:path';
import { parseArgs } from 'node:util';

const { values } = parseArgs({ options: {
  before: { type: 'string' }, after: { type: 'string' }, out: { type: 'string' },
} });
if (!values.before || !values.after || !values.out) throw new Error('--before, --after and --out are required');

// The plan's parts, in plan order. The first match names a surface's part. The page lists
// the parts with something on both sides first.
const PARTS = [
  ['1.2', 'Viagens (gerenciador)', /^popup-trips-/, 'Ainda não existe no nativo: é a parte 1.2.'],
  ['2.1', 'Widget CÂMERA', /^widget-camera-/, 'Na 1.0.3 o widget sai vazio aqui: a captura roda sem as câmeras do carro.'],
  ['2.3', 'Widget MAPA', /^widget-map-/, 'Na 1.0.3 o widget sai vazio aqui: a captura roda sem o mapa do carro.'],
  ['2.4', 'NAVEGAÇÃO', /^(widget|popup)-navigation-/],
  ['3.1', 'Energia: consumo', /^(widget|popup)-consumption-/],
  ['3.2', 'Autonomia', /^(widget|popup)-range-/],
  ['3.3', 'Clima', /^(widget|popup)-climate-/],
  ['4.1', 'Relógio, perfil e fluxo de energia', /^(widget|popup)-(clock|profile|power)-/],
  ['4.3', 'Configuração do widget e seletores', /^(picker|layout)-|^popup-graphs-editor-/],
  ['4.4', 'Telas e papel de parede', /^(board|wallpaper)-/],
  ['4.5', 'Cards: condução e gráficos', /^(widget|popup)-(driving|graphs)-/],
  ['4.6', 'Mídia', /^(widget|popup)-media-/],
  ['4.7', 'Status, teto e ajustes', /^(widget|popup)-(status|roof)-|^settings-/],
];
// Surfaces the native launcher does not have yet; anything else missing is just not captured.
const NOT_NATIVE = /^widget-(camera|map)-|^popup-trips-/;

const list = (dir) => fs.readdirSync(dir).filter((f) => f.endsWith('.png')).map((f) => f.slice(0, -4));
const before = new Set(list(values.before));
const after = new Set(list(values.after));
const names = [...new Set([...before, ...after])].sort();

const rows = names.map((name) => {
  const part = PARTS.find(([, , re]) => re.test(name)) || ['–', 'Outros', null];
  const theme = /-light(-|$)/.test(name) ? 'light' : 'dark';
  const kind = name.startsWith('widget-') ? 'widget' : 'screen';
  const state = before.has(name) && after.has(name) ? 'both'
    : !after.has(name) ? (NOT_NATIVE.test(name) ? 'missing' : 'uncaptured') : 'native';
  return { name, part: part[0], title: part[1], theme, kind, state };
});

fs.rmSync(values.out, { recursive: true, force: true });
for (const [side, dir, set] of [['a', values.before, before], ['b', values.after, after]]) {
  fs.mkdirSync(path.join(values.out, side), { recursive: true });
  for (const name of set) fs.copyFileSync(path.join(dir, name + '.png'), path.join(values.out, side, name + '.png'));
}

const both = (id) => rows.some((r) => r.part === id && r.state === 'both');
const parts = PARTS.map(([id, title, , note]) => ({ id, title, note: note || '' }))
  .filter((p) => rows.some((r) => r.part === p.id))
  .sort((x, y) => both(y.id) - both(x.id));
if (rows.some((r) => r.part === '–')) parts.push({ id: '–', title: 'Outros', note: '' });
const page = fs.readFileSync(new URL('./port-reference.html', import.meta.url), 'utf8')
  .replace('/*DATA*/null', JSON.stringify({ rows, parts, made: new Date().toLocaleDateString('sv-SE') }).replace(/</g, '\\u003c'));
fs.writeFileSync(path.join(values.out, 'index.html'), page);
console.log(`${rows.length} surfaces: ${rows.filter((r) => r.state === 'both').length} on both sides -> ${values.out}`);
