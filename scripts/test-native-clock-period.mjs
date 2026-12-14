// Compare Monogram AM/PM placement, weight and color with the shipped SVG.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const read = path => readFileSync(new URL('../' + path, import.meta.url), 'utf8');
const web = { window: {} };
for (const file of ['clock-core', 'clock-faces']) {
  vm.runInNewContext(read('assets/' + file + '.js'), web);
}
const { H6ClockCore, H6ClockFaces } = web.window;
const java = read('app/src/main/java/com/havalh6/viewer/NativeDesktopClock.java');
const split = java.slice(java.indexOf('private void drawSplit('), java.indexOf('private void digits('));
assert.match(split, /String period = snapshot\.period;/);
const sizes = { '1x1': 'case SMALL', '1x2': 'case TALL', '2x1': 'case WIDE', '2x2': 'case SQUARE', rail: 'default' };
for (const [size, branch] of Object.entries(sizes)) {
  const body = split.split(branch + ':')[1].split('break;')[0];
  const call = body.match(/(center|start|end)\(canvas, period, ([^)]+)\)/);
  assert.ok(call, size);
  const [x, y, font, color, weight] = call[2].split(/,\s*/);
  for (const time of ['23:59', '00:00', '12:00']) {
    const snap = H6ClockCore.snapshot(Date.parse('2026-03-05T' + time + ':00Z'),
      { hourFormat: '12' }, { locale: 'en-US', timeZone: 'UTC' });
    const svg = H6ClockFaces.render('split', snap, { size, accent: '#123456' });
    const tag = svg.match(/<text [^>]+>(?:AM|PM)<\/text>/)[0];
    const attributes = Object.fromEntries([...tag.matchAll(/([\w-]+)="([^"]+)"/g)].map(m => m.slice(1)));
    assert.deepEqual([x, y, font.replace(/f$/, ''), color, weight, call[1]], [
      attributes.x, attributes.y, attributes['font-size'],
      { '#123456': 'accent', '#aebdc2': 'muted' }[attributes.fill],
      { 600: 'MEDIUM', 700: 'BOLD' }[attributes['font-weight']],
      attributes['text-anchor'] === 'middle' ? 'center' : attributes['text-anchor']
    ], size + ' ' + time);
  }
}
