// Native text is DM Sans: the theme sets it, and code that picks a face asks NativeFonts.
import assert from 'node:assert/strict';
import {readFileSync, readdirSync} from 'node:fs';
const dir = new URL('../app/src/main/java/com/havalh6/viewer/', import.meta.url);
const res = new URL('../app/src/main/res/', import.meta.url);
// The A/C overlay keeps its thin Roboto on purpose; the demo video draws its own frames.
const own = new Set(['NativeFonts.java', 'ClimateOverlay.java', 'DemoVideo.java']);
const sources = Object.fromEntries(readdirSync(dir).filter(n => n.endsWith('.java') && !own.has(n))
  .map(n => [n, readFileSync(new URL(n, dir), 'utf8')]));
const styles = readFileSync(new URL('values/styles.xml', res), 'utf8');
const family = readFileSync(new URL('font/dm_sans.xml', res), 'utf8');
function check(files, theme, fonts) {
  for (const [name, s] of Object.entries(files)) {
    assert.doesNotMatch(s, /Typeface\.create\(\s*(?:"sans-serif|[^;]*\?\s*"sans-serif)/, `${name} asks Android for Roboto`);
    assert.doesNotMatch(s, /Typeface\.(?:DEFAULT|DEFAULT_BOLD|SANS_SERIF)\b/, `${name} uses the system face`);
  }
  assert.match(theme, /name="android:fontFamily">@font\/dm_sans</, 'the theme draws every view in DM Sans');
  for (const [w, f] of [[300, 'light'], [400, 'regular'], [600, 'semibold'], [700, 'bold']])
    assert.match(fonts, new RegExp(`fontWeight="${w}"[^>]*@font/dm_sans_${f}|@font/dm_sans_${f}[^>]*fontWeight="${w}"`), `DM Sans ${w}`);
  const main = files['MainActivity.java'];
  assert.ok(main.indexOf('NativeFonts.load(this)') > 0 && main.indexOf('NativeFonts.load(this)') < main.indexOf('setContentView('),
    'the faces load before the first screen');
}
check(sources, styles, family);
const bad = [
  [{...sources, 'X.java': 'paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));'}, styles, family],
  [{...sources, 'X.java': 't.setTypeface(Typeface.create(on ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));'}, styles, family],
  [{...sources, 'X.java': 't.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);'}, styles, family],
  [sources, styles.replace('@font/dm_sans<', 'sans<'), family],
  [sources, styles, family.replace('fontWeight="600"', 'fontWeight="500"')],
  [{...sources, 'MainActivity.java': sources['MainActivity.java'].replace('NativeFonts.load(this);', '')}, styles, family],
];
for (const args of bad) assert.throws(() => check(...args));
console.log('PASS native text is DM Sans (theme, weights, no system faces, loaded first) + 6 negative controls; rendering requires device');
