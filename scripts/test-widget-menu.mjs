/* Hold opens a sheet on the left and slides the widget beside it. */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const html = readFileSync(resolve(root, 'index.html'), 'utf8').replace(/\r\n/g, '\n');

function method(name) {
  const start = html.indexOf(`  ${name}(`);
  assert.ok(start >= 0, `missing ${name}()`);
  const brace = html.indexOf('{', start);
  let depth = 0;
  for (let i = brace; i < html.length; i++) {
    if (html[i] === '{') depth++;
    if (html[i] === '}' && --depth === 0) return html.slice(start, i + 1);
  }
  throw new Error(`unterminated ${name}()`);
}

const sheetStart = html.indexOf('class="hv-widget-stage-sheet"');
assert.ok(sheetStart >= 0, 'hold sheet exists');
const sheet = html.slice(sheetStart, html.indexOf('</template>', sheetStart));
for (const token of [
  'stageDismiss', 'stageRemove', 'stageTheme', 'stageEdit', 'stageResize', 'stageMove',
  'aria-label="Redimensionar"', '>Redimensionar</span>', 'aria-label="Mover"',
  'stageRangeOpen', '>Todos</small>', 'stageFaceInfo', 'stageUnitKm',
]) assert.ok(sheet.includes(token), `sheet missing ${token}`);
assert.ok(!sheet.includes('>Ajustes</'), 'the sheet does not rename the shared range options');
const editBeforeTheme = (src) => {
  const editAt = src.indexOf('onClick="{{ stageEdit }}"');
  const themeAt = src.indexOf('onClick="{{ stageTheme }}"');
  return editAt >= 0 && themeAt > editAt;
};
assert.ok(editBeforeTheme(sheet), 'Abrir is the first action');
const swapped = sheet.replace('onClick="{{ stageEdit }}"', 'onClick="{{ __edit }}"')
  .replace('onClick="{{ stageTheme }}"', 'onClick="{{ stageEdit }}"')
  .replace('onClick="{{ __edit }}"', 'onClick="{{ stageTheme }}"');
assert.ok(!editBeforeTheme(swapped), 'negative control: Abrir stays above the theme');
assert.ok(sheet.includes('stageStatusOpen') && sheet.includes('>BAR</button>') && sheet.includes('stageTempC'), 'status edits the shared tire units beside the card');

const fields = method('_widgetStageFields');
assert.match(fields, /eff === 'light' \? 'Claro' : 'Escuro'/, 'the theme button names the theme on screen');
assert.doesNotMatch(fields.replace("eff === 'light' ? 'Claro'", "eff === 'light' ? 'Escuro'"), /eff === 'light' \? 'Claro' : 'Escuro'/, 'negative control: a light card must not be labelled Escuro');
assert.ok(fields.includes("stageStatusOpen: item.type === 'status'") && fields.includes("_setTireDisplayUnits('bar'"), 'status pressure and temperature are the shared tire units');
assert.ok(!fields.replace("stageStatusOpen: item.type === 'status'", 'stageStatusOpen: false').includes("stageStatusOpen: item.type === 'status'"), 'negative control: only a status hold shows the tire units');

const shift = method('_widgetStageShift');
assert.match(shift, /Math\.min\(1,\s*slotW \/ cardW,\s*boardH \/ cardH\)/, 'a card scales down only when the slot is smaller, and never scales up');
assert.doesNotMatch(shift.replace('Math.min(1, ', 'Math.min('), /Math\.min\(1,\s*slotW \/ cardW/, 'negative control: the scale must be capped at 1');
assert.match(shift, /col \* 2 \+ gap/, 'the sheet reserves two columns');

const view = method('_widgetItemView');
assert.ok(view.includes("menuOpen ? ' hv-stage-on'"), 'the held card is the one that slides');
assert.ok(view.includes('widgetStageArmed') && view.includes('transform:translate('), 'the slide is one transform, kept across renders');
assert.ok(!view.replace("menuOpen ? ' hv-stage-on'", '').includes('hv-stage-on'), 'negative control: only the held card leaves the grid visually');

const dismiss = method('_dismissWidgetMenu');
assert.match(dismiss, /widgetStageX: 0/, 'closing slides the card back before the sheet goes');
assert.match(dismiss, /setTimeout\(/, 'the sheet stays up for the return transition');

const dim = html.match(/#hv-root\.hv-widget-staging \.hv-widget-card:not\(\.hv-stage-on\) \{[^}]*\}/);
assert.ok(dim && /opacity:\s*\.42/.test(dim[0]) && /pointer-events:\s*none/.test(dim[0]), 'the other widgets dim and stop taking taps');

console.log('widget-menu contracts: ok');
