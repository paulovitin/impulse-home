// No device access. Every process call must match a simulated package-manager operation.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {grantMediaAccess} from './native-media-access.mjs';

const viewer = 'com.havalh6.viewer', home = 'com.havalh6.impulsenative';
const component = pkg => pkg + '/' + viewer + '.MediaNotificationListener';
const both = ['--record-audio', '--notification-listener'];

function fixture({installed = [viewer, home], enabled = [component(viewer)], launcher = home + '/.NativeHomeActivity',
  service = component(home), deny = false} = {}) {
  const writes = [], listeners = new Set(enabled);
  const run = (file, argv) => {
    assert.equal(file, 'mock');
    assert.deepEqual(argv.slice(0, 3), ['-s', 'test-device', 'shell']);
    const cmd = argv.slice(3).join(' ');
    if (cmd === 'am get-current-user') return '10\r\n';
    if (cmd.startsWith('pm list packages -e --user 10 ')) return installed.map(p => 'package:' + p).join('\r\n');
    if (cmd.startsWith('cmd package resolve-activity --brief --user 10 ') && cmd.endsWith('-p ' + home)) return launcher;
    if (cmd.startsWith('cmd package query-services --brief --user 10 ') && cmd.endsWith('-p ' + home)) return service;
    if (cmd === 'settings --user 10 get secure enabled_notification_listeners') return [...listeners].join(':');
    writes.push(cmd);
    if (cmd.startsWith('pm grant --user 10 ')) return '';
    if (cmd.startsWith('cmd notification allow_listener ') && !deny) listeners.add(argv.at(-2));
    return '';
  };
  return {writes, listeners, grant: flags => grantMediaAccess(['--adb', 'mock', '--serial', 'test-device', ...flags], run)};
}
const audio = pkg => 'pm grant --user 10 ' + pkg + ' android.permission.RECORD_AUDIO';
const notify = pkg => 'cmd notification allow_listener ' + component(pkg) + ' 10';
for (const options of [{installed: []}, {installed: [viewer]}, {installed: [viewer, home + '.preview']},
  {launcher: viewer + '/.MainActivity'}, {service: component(viewer)}]) {
  const f = fixture(options);
  assert.throws(() => f.grant(both), /Missing|Unexpected/);
  assert.deepEqual(f.writes, []);
}
const shared = fixture();
assert.throws(() => shared.grant([]), /Select a media permission/);
assert.throws(() => shared.grant(['--unknown', ...both]));
assert.deepEqual(shared.writes, []);
shared.grant(both);
assert.deepEqual(shared.writes, [audio(home), notify(home)]);
assert.deepEqual([...shared.listeners], [component(viewer), component(home)]);
shared.grant(['--notification-listener']);
assert.equal(shared.writes.length, 2);
const only = fixture({installed: [home]});
only.grant(['--record-audio']);
assert.deepEqual(only.writes, [audio(home)]);
const denied = fixture({deny: true});
assert.throws(() => denied.grant(['--notification-listener']), /Failed media grants/);
assert.deepEqual(denied.writes, [notify(home)]);
const read = name => readFileSync(new URL(name, import.meta.url), 'utf8');
assert.match(read('../app/build.gradle'), /launcherActivity: "com\.havalh6\.impulsenative\.NativeHomeActivity"/);
assert.match(read('../app/src/main/AndroidManifest.xml'), /android:name="\.MediaNotificationListener"/);
assert.throws(() => grantMediaAccess(['--record-audio']), /serial/);
const onlyNative = fixture({enabled: []});
onlyNative.grant(['--notification-listener']);
assert.deepEqual(onlyNative.writes, [notify(home)]);
assert.deepEqual([...onlyNative.listeners], [component(home)]);
console.log('Native media access preserves other listeners and targets one installed launcher.');
