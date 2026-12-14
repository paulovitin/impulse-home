import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const native = readFileSync(
  resolve(root, 'app/src/main/java/com/havalh6/viewer/MainActivity.java'), 'utf8').replace(/\r\n/g, '\n');

function blockFrom(source, token, label = token) {
  const start = source.indexOf(token);
  assert.ok(start >= 0, `missing ${label}`);
  const brace = source.indexOf('{', start);
  assert.ok(brace >= 0, `missing body for ${label}`);
  let depth = 0;
  for (let i = brace; i < source.length; i++) {
    if (source[i] === '{') depth++;
    if (source[i] === '}' && --depth === 0) return source.slice(start, i + 1);
  }
  throw new Error(`unterminated ${label}`);
}

function includesAll(source, values, label) {
  for (const value of values) {
    assert.ok(source.includes(value), `${label}: expected ${value}`);
  }
}

const nativeActions = native.slice(
  native.indexOf('BOTTOM_CARD_ACTIONS'),
  native.indexOf('));', native.indexOf('BOTTOM_CARD_ACTIONS')) + 3);
assert.match(nativeActions, /['"]openDriving['"]/, 'native action allow-list must include openDriving');
assert.ok(native.includes('"car.ev.setting.pedal_control_enable"'),
  'one-pedal must be on the native writable allow-list');
includesAll(native, [
  'String longAction = raw.optString("longAction", "").trim();',
  'if (!BOTTOM_CARD_ACTIONS.contains(longAction)) longAction = "";',
  'card.setOnLongClickListener(',
], 'long press is gated like every other command');

includesAll(native, [
  'private void drawCodeBadge(',
  'if (!descriptor.glyphText.isEmpty())',
  'String glyphText = cleanBottomCardText(raw.optString("glyphText", ""), 6);',
], 'the rail draws the code badge');
assert.ok(!native.includes('isDrivingSetCommand') && !native.includes('showQuickMenu(v,'),
  'the native rail must not carry a driving quick menu');
includesAll(native, [
  'callViewerDock(cardDescriptor.action);',
], 'the rail card body fires its action (openDriving)');
includesAll(native, [
  'private android.graphics.drawable.Drawable makeQuickMenuItemBackground(',
  'item.setGravity(android.view.Gravity.CENTER);',
  'item.setBackground(makeQuickMenuItemBackground(row.selected, last, density));',
  'states.addState(new int[] { android.R.attr.state_pressed }, pressed);',
], 'menu rows are centred pills with a pressed state');
// Each driving card carries a soft wash in its mode's colour. Painted, not
// shipped: no assets, no cold-start cost, both themes from one recipe, and no
// redistribution question. The theme pass rebuilds every card background, so it
// has to carry the wash or the cards repaint flat on the next payload.
includesAll(native, [
  'private int drivingWashColor(String state)',
  'private int washForCardView(View card)',
  'makeFrostStateDrawable(card.isSelected(), density,',
  'RADIAL_GRADIENT',
], 'the rail cards wear a mode wash that survives a theme sync');

function checkAccentRefresh(source) {
  includesAll(blockFrom(source, '    private void applyDockIndicators(', 'native payload'),
    ['dockAccentColor = next;', 'refreshAllDockPlates();'], 'accent reaches theme refresh');
  includesAll(blockFrom(source, '    private void refreshAllDockPlates(', 'dock theme'),
    ['refreshQuickCardsTheme();'], 'card theme refresh is reached');
  const theme = blockFrom(source, '    private void refreshQuickCardsTheme(', 'card theme');
  includesAll(theme, ['dockAccentColor', 'tintFrostText(card);',
    'quickCardGraphics.values()', 'graphic.invalidate();'], 'reused cards retint and redraw');
  includesAll(blockFrom(source, '    private final class QuickCardGraphicView extends View', 'card graphic'),
    ['int accent = dockAccentColor;'], 'graphics read the current accent');
}
checkAccentRefresh(native);
for (const from of ['dockAccentColor = next;', 'refreshAllDockPlates();',
  'refreshQuickCardsTheme();', 'tintFrostText(card);', 'graphic.invalidate();', 'int accent = dockAccentColor;']) {
  assert.throws(() => checkAccentRefresh(native.replaceAll(from, '')), 'accent negative control: ' + from);
}
// The accent still owns selection and liveness everywhere on these cards; a
// card-wide fill in that colour would drown the signal.
assert.ok(!/case "eco": return dockAccentColor/.test(native),
  'the wash must not be the configured accent');

includesAll(native, [
  'private String sanitizeGlyphPath(String value)',
  'private void drawGlyphPath(',
  'drawGlyphPath(c, descriptor.glyph,',
], 'native glyph parser');
for (const gone of ['ecoGlyph', 'boltGlyph', 'snowGlyph', 'duneGlyph', 'mudGlyph',
  'awdGlyph', 'wheelGlyph', 'roadGlyph', 'drawUnitPath']) {
  assert.ok(!native.includes(gone), 'hand-drawn glyph left behind: ' + gone);
}

for (const state of ['eco', 'normal', 'sport', 'snow', 'sand', 'mud', 'awd']) {
  assert.ok(native.includes(`case "${state}":`), `native drive-mode state ${state}`);
}
for (const state of ['hev', 'evp', 'ev']) {
  assert.ok(native.includes(`case "${state}":`), `native power-mode state ${state}`);
}
includesAll(native, [
  'private String sanitizeDrivingState(String value)',
  'DRIVING_CARD_IDS',
  'private void drawStepDots(',
  'private void drawGlyphPath(',
], 'native rail graphics');
// A tap on the graphic is a command, so it passes the same allow-list as a tap
// on the card; an unknown one degrades to no icon action.
includesAll(native, [
  'String iconAction = raw.optString("iconAction", "").trim();',
  'if (!BOTTOM_CARD_ACTIONS.contains(iconAction)) iconAction = "";',
  'graphic.setOnClickListener(v -> callViewerDock(iconCommand));',
], 'icon quick action is gated');

// The rail editor replaces the body's long listener during every rebuild.
// A hold on the clickable graphic must be consumed before Android can send a tap.
const icon = blockFrom(native, 'if (!descriptor.iconAction.isEmpty())');
const recovery = blockFrom(icon,
  'if ("regen".equals(descriptor.id) && "openDrivingOnePedal".equals(descriptor.longAction))',
  'recovery graphic hold');
const hold = blockFrom(recovery, 'graphic.setOnLongClickListener(');
includesAll(recovery, ['final String longCommand = descriptor.longAction;'], 'recovery action');
assert.match(hold, /if \(!railEditMode\)\s*\{[^}]*callViewerDock\(longCommand\);\s*\}\s*return true;/,
  'a recovery hold opens driving once and consumes release even during an edit transition');
assert.equal((hold.match(/callViewerDock\(/g) || []).length, 1, 'a hold must not cycle recovery');
includesAll(blockFrom(native, 'private void bindRailEditLongPress()'),
  ['card.setOnLongClickListener(', 'callViewerDock("openRailEdit");'], 'card body still edits the rail');

console.log('Driving card contracts: ok');
