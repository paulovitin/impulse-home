import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// Home selection lives in Impulse. The viewer must not grow a settings button
// that opens Android's home chooser.
const java = readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/MainActivity.java', import.meta.url), 'utf8');

function check(native) {
  assert.doesNotMatch(native, /ACTION_HOME_SETTINGS/);
  assert.doesNotMatch(native, /openHomeSettings/);
}

check(java);
assert.throws(() => check(java + '\nACTION_HOME_SETTINGS'));
assert.throws(() => check(java + '\nopenHomeSettings'));
console.log('PASS home settings stay out of the viewer');
