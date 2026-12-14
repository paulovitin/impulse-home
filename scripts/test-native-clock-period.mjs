// Keep the Monogram period aligned in each native card size.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = path => readFileSync(new URL('../' + path, import.meta.url), 'utf8');
const java = read('app/src/main/java/com/havalh6/viewer/NativeDesktopClock.java');
const split = java.slice(java.indexOf('private void drawSplit('), java.indexOf('private void digits('));
assert.match(split, /String period = snapshot\.period;/);
const layouts = {
  SMALL: ['118', '108', '6.5', 'muted', 'MEDIUM', 'center'],
  TALL: ['105', '152', '8', 'accent', 'BOLD', 'end'],
  SQUARE: ['128', '163', '11', 'muted', 'BOLD', 'start'],
  WIDE: ['222', '114', '8', 'muted', 'MEDIUM', 'center'],
  rail: ['181', '114', '7', 'muted', 'MEDIUM', 'center'],
};
for (const [size, expected] of Object.entries(layouts)) {
  const branch = size === 'rail' ? 'default' : 'case ' + size;
  const body = split.split(branch + ':')[1].split('break;')[0];
  const call = body.match(/(center|start|end)\(canvas, period, ([^)]+)\)/);
  assert.ok(call, size);
  const [x, y, font, color, weight] = call[2].split(/,\s*/);
  assert.deepEqual([x, y, font.replace(/f$/, ''), color, weight, call[1]], expected, size);
}
