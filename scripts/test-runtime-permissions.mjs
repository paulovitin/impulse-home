import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// Location, storage and notification access stay on screen until granted.
const html = readFileSync(new URL('../index.html', import.meta.url), 'utf8');
const java = readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/MainActivity.java', import.meta.url), 'utf8');

const box = html.match(/class="hv-perm-offer-box"[\s\S]*?<\/div>\s*<\/div>/);
assert.ok(box, 'the permission prompt has a box');
assert.equal((box[0].match(/<button/g) || []).length, 2, 'Permitir plus a close');
assert.match(box[0], />Permitir<\/button>/);
assert.match(box[0], /runtimePermDismiss/, 'the close button hides the prompt');
assert.match(box[0], /acesso à mídia/);
assert.match(box[0], /A localização mostra a cidade/);
assert.match(box[0], /O armazenamento guarda/);
assert.match(box[0], /volta em 10 segundos/);
assert.doesNotMatch(box[0], /Agora não|Pular|Não perguntar/);
assert.match(html, /runtimePermShowMedia:/, 'media is one of the rows');
assert.match(html, /_runtimePermBlocked\(\)/, 'the prompt waits out splash and first-run');
assert.match(html, /_runtimePermSnoozeUntil = Date\.now\(\) \+ 10000/,
  'closing hides the prompt for 10 seconds');
assert.match(html, /_syncRuntimePermOffer\(\);\s*\}, 10000\)/,
  'the prompt returns on that same 10 second timer');
assert.match(html, /const snoozed = this\._runtimePermSnoozeUntil && Date\.now\(\) < this\._runtimePermSnoozeUntil/,
  'a sync during the wait must not reopen the prompt');
assert.match(html, /const open = !!missing && !snoozed/,
  'the prompt returns only while something is still missing');
assert.match(html, /clearTimeout\(this\._runtimePermSnoozeTimer\)/,
  'leaving the page cancels the return');

assert.match(java, /missing\.append\("media"\)/, 'notification access is part of the missing list');
assert.match(java, /ACTION_NOTIFICATION_LISTENER_SETTINGS/, 'Permitir opens notification access after the runtime grants');
assert.match(java, /ACTION_APPLICATION_DETAILS_SETTINGS/, 'a permanent denial opens the app permission screen');
assert.match(java, /notifyRuntimePermOffer\(\)/, 'coming back rechecks the prompt');
assert.doesNotMatch(java, /placeLocationAsked/, 'a denial is not latched for the process');
assert.doesNotMatch(java, /A denial is not retried/);

assert.throws(() => {
  assert.match(java.replace('missing.append("media")', 'missing.append("nope")'), /missing\.append\("media"\)/);
});

const native = file => readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/'+file+'.java', import.meta.url), 'utf8');
const home = native('NativeHome');
const offer = native('NativePermissionOffer');
function checkLocationReturn(activity) {
  assert.match(activity, /boolean missingLocation = !hasLocationPermission\(\);\s*startActivity\(intent\);\s*checkStorageOnReturn = missingStorage;\s*checkLocationOnReturn = missingLocation;/);
  assert.match(activity, /protected void onResume\(\) \{\s*super\.onResume\(\);\s*if \(checkLocationOnReturn\) \{\s*checkLocationOnReturn = false;\s*if \(hasLocationPermission\(\) && placeGlance != null\) placeGlance\.pokeNow\(\);\s*\}\s*if \(checkStorageOnReturn\)/);
}
checkLocationReturn(java);
assert.throws(() => checkLocationReturn(java.replace('checkLocationOnReturn = missingLocation;', 'checkLocationOnReturn = false;')));
assert.throws(() => checkLocationReturn(java.replace('if (hasLocationPermission() && placeGlance != null) placeGlance.pokeNow();', 'placeGlance.pokeNow();')));
function checkNative(source, prompt) {
  // The parallel launcher must identify its own entry in Android settings.
  assert.match(prompt, /CharSequence app = getContext\(\)\.getApplicationInfo\(\)\.loadLabel\(getContext\(\)\.getPackageManager\(\)\);/);
  assert.match(prompt, /CharSequence label = context\.getApplicationInfo\(\)\.loadLabel\(context\.getPackageManager\(\)\);\s*return "Ative o " \+ label \+ " em Acesso às notificações\.";/);
  const dynamic = new Map([
    ['Para o Impulse Home funcionar por completo, confirme o que ainda falta.', '"Confirme as permissões que faltam para o " + app + "."'],
    ['O acesso à mídia deixa o cartão mostrar a música que está tocando. Na tela do Android, ative o Impulse Home em Acesso às notificações.',
      '"Para mostrar a música atual, libere o acesso às notificações. " + notificationHint(getContext())']
  ]);
  for (const [,text] of box[0].matchAll(/<(?:strong|p)(?: [^>]*)?>([^<]+)</g)) {
    assert(prompt.includes(dynamic.get(text) ?? '"'+text+'"'), 'Missing explanation '+text);
  }
  for (const [key,match] of [['location','A localização'],['storage','O armazenamento'],['media','Para mostrar a música atual']]) {
    const row = prompt.split('case "' + key + '":')[1]?.split('break;')[0];
    assert(row?.includes(match), 'Wrong condition for '+key);
  }
  assert.match(prompt, /close\.setOnClickListener\(v -> home\.dismissPermissions\(false\)\)/);
  assert.match(prompt, /allow\.setOnClickListener\(v -> home\.dismissPermissions\(true\)\)/);
  assert.match(source, /if \(missing\.isEmpty\(\)\) return;\s*offer = new NativePermissionOffer\(this,missing\)/);
  assert.match(prompt, /super\(home\.getContext\(\)\);[\s\S]*?\n        setClickable\(true\);/);
  assert.match(source, /void dismissPermissions\(boolean allow\)\s*\{\s*deferPermissions\(10000\);/);
  assert.match(source, /void deferPermissions\(long delayMs\)\s*\{\s*permissionAt = SystemClock\.uptimeMillis\(\) \+ delayMs;\s*refreshPermissions\(\);/);
  assert.match(source, /if \(allow\) launcher\.requestRuntimePermissions\(\)/);
}
checkNative(home,offer);
assert.throws(() => checkNative(home,offer.replace('notificationHint(getContext())','"Impulse Home"')));
assert.throws(() => checkNative(home,offer.replace('context.getApplicationInfo().loadLabel(context.getPackageManager())','"Impulse Home"')));
assert.throws(() => checkNative(home,offer.replace('case "media":','case "other":')));
assert.throws(() => checkNative(home,offer.replace('dismissPermissions(false)','dismissPermissions(true)')));
assert.throws(() => checkNative(home.replace('deferPermissions(10000)', 'deferPermissions(1000)'),offer));
assert.throws(() => checkNative(home.replace(' + delayMs;', ' + 1000;'),offer));
assert.throws(() => checkNative(home,offer.replace('setClickable(true);','setClickable(false);')));
console.log('PASS runtime permission prompt includes media, closes, and returns');
