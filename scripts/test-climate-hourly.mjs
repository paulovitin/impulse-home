// Hour strip in the wide climate popup: five hours, temperature above the hour.
// Precipitation is drops before the sky icon: one low, two medium, three high.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

const html = fs.readFileSync(new URL('../index.html', import.meta.url), 'utf8');
const script = html.match(/<script type="text\/x-dc" data-dc-script>([\s\S]*?)<\/script>/)[1];
const context = vm.createContext({ DCLogic: class {}, window: {}, performance, console, setTimeout, clearTimeout });
vm.runInContext(script + ';globalThis.ClimateComponent=Component;', context);

const app = Object.create(context.ClimateComponent.prototype);
app._weatherIconFor = (code) => (code === 3 ? 'cloudy' : '');

assert.equal(app._climHourlyHtml(null), '', 'no hours means an empty strip, not a row of dashes');
assert.equal(app._climRainMark(10), '', 'under 20% draws no precipitation mark');
assert.equal(app._climRainMark(null), '');

function drops(p) {
  const mark = app._climRainMark(p);
  return (mark.match(/<svg /g) || []).length;
}
assert.equal(drops(31), 1, '20–39% is one drop');
assert.equal(drops(39), 1);
assert.equal(drops(40), 2, '40–69% is two drops');
assert.equal(drops(68), 2);
assert.equal(drops(70), 3, '70% and above is three drops');
assert.equal(drops(94), 3);
assert.match(app._climRainMark(31), /chuva baixa/);
assert.match(app._climRainMark(68), /chuva média/);
assert.match(app._climRainMark(94), /chuva alta/);

const low = app._climHourlyHtml({
  feels: 38, uv: 9,
  hours: [{ h: '12h', code: 2, t: 33, p: 10 }],
});
assert.match(low, /Sensação 38°/);
assert.match(low, /UV 9 muito alto/);
assert.equal(low.includes('%'), false, 'the strip does not print a percent');
assert.equal(low.includes('hv-clim-pops'), false);
const hour = low.slice(low.indexOf('<div class="hv-clim-hour">'));
const tempAt = hour.indexOf('hv-clim-fday-temp');
const nameAt = hour.indexOf('hv-clim-fday-name');
const sepAt = hour.indexOf('hv-clim-hour-sep');
assert.ok(tempAt > 0 && sepAt > tempAt && nameAt > sepAt, 'the hour follows the temperature, with the rule between them');

const wet = app._climHourlyHtml({
  hours: [
    { h: '13h', code: 3, t: 32, p: 31 },
    { h: '14h', code: 3, t: 31, p: 68 },
    { h: '15h', code: 0, t: 30, p: 94 },
    { h: '16h', code: 0, t: 29, p: 40 },
    { h: '17h', code: 0, t: 28, p: 55 },
    { h: '18h', code: 0, t: 27, p: 10 },
  ],
});
assert.equal((wet.match(/class="hv-clim-hour"/g) || []).length, 5, 'five hours are drawn');
assert.equal(wet.includes('18h'), false, 'the sixth hour is dropped');
assert.equal(wet.includes('%'), false);
const first = wet.slice(wet.indexOf('hv-clim-hour-main'), wet.indexOf('hv-clim-fday-icon'));
assert.equal((first.match(/<svg /g) || []).length, 1, 'the drop sits before the sky icon');
assert.match(wet, /cloudy\.png/, 'a known sky code still picks an icon');

const cssAt = html.indexOf('/* Next five hours:');
const css = html.slice(cssAt, html.indexOf('.hv-clim-rows {', cssAt));
assert.match(css, /\.hv-clim-hour-sep \{[^}]*height: 1px/);
assert.match(css, /\.hv-clim-pops \{[^}]*#63b7ff/);
