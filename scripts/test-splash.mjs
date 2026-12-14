import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const java = readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/MainActivity.java', import.meta.url), 'utf8');
const home = readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/NativeHome.java', import.meta.url), 'utf8');
const gradle = readFileSync(new URL('../app/build.gradle', import.meta.url), 'utf8');
function noSplash(activity, dashboard, build) {
  assert.doesNotMatch(activity + dashboard, /NativeIntro|[sS]plash|[Bb]ootHud|introVideo/);
  assert.match(build, /exclude[^}]*"app-splash\.mp4"/);
  assert.ok(dashboard.indexOf('enterDashboard();') >= 0);
  assert.ok(dashboard.indexOf('enterDashboard();') < dashboard.indexOf('resumeCache.load('));
  assert.ok(activity.includes('home.rememberFrame();'));
  assert.ok(dashboard.includes('scene.captureFrame()'));
  // ResumeCache validates and decodes the saved pose on its worker thread.
  // Keep the cached image until the matching frame is displayed.
  assert.match(dashboard, /scene\.restoreFrame\(entry\.pose,\s*firstDisplayed\);/);
  assert.match(dashboard, /if \(!launch\.active\(token\)\) \{\s*if \(entry != null\) entry\.bitmap\.recycle\(\);\s*return;\s*\}/);
}
noSplash(java, home, gradle);
assert.throws(() => noSplash(java+'setupSplashSkip();', home, gradle));
assert.throws(() => noSplash(java, home, gradle.replace('app-splash.mp4','')));
assert.throws(() => noSplash(java, home.replace('scene.restoreFrame(entry.pose,',''), gradle));
assert.throws(() => noSplash(java, home.replace('entry.pose,firstDisplayed','entry.pose,null'), gradle));
assert.throws(() => noSplash(java, home.replace('!launch.active(token)','false'), gradle));
assert.throws(() => noSplash(java, home.replace('entry.bitmap.recycle();',''), gradle));
assert.throws(() => noSplash(java.replace('home.rememberFrame();',''), home, gradle));
console.log('PASS direct Android launch, scene capture and negative controls');
