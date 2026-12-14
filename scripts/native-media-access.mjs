// Opt-in permissions for the installed parallel launcher only. Never replace a package or the secure listener list.
import {execFileSync} from 'node:child_process';
import {resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import {parseArgs} from 'node:util';

const viewer = 'com.havalh6.viewer';
const pkg = 'com.havalh6.impulsenative';

export function grantMediaAccess(args, run = execFileSync) {
  const {values: opts} = parseArgs({args, options: {
    adb: {type: 'string', default: 'adb'}, serial: {type: 'string'},
    'record-audio': {type: 'boolean'}, 'notification-listener': {type: 'boolean'},
  }});
  if (!opts.adb?.trim() || !opts.serial?.trim()) throw new Error('Specify adb and one device serial.');
  if (!opts['record-audio'] && !opts['notification-listener']) throw new Error('Select a media permission.');
  const shell = (...cmd) => run(opts.adb, ['-s', opts.serial, 'shell', ...cmd],
    {encoding: 'utf8', timeout: 15000}).trim();
  const user = shell('am', 'get-current-user');
  if (!/^\d+$/.test(user)) throw new Error('Unknown Android user.');
  const packages = shell('pm', 'list', 'packages', '-e', '--user', user, pkg);
  if (!packages.split(/\r?\n/).includes('package:' + pkg)) throw new Error('Missing or disabled: ' + pkg);

  // The launcher changes with applicationId. The notification service keeps its Java namespace.
  const listener = pkg + '/' + viewer + '.MediaNotificationListener';
  const hasComponent = (text, name) => text.split(/[\s:]+/).some(component =>
    component === pkg + '/' + name || (name.startsWith(pkg + '.') && component === pkg + '/' + name.slice(pkg.length)));
  const activity = shell('cmd', 'package', 'resolve-activity', '--brief', '--user', user,
    '-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.LAUNCHER', '-p', pkg);
  if (!hasComponent(activity, pkg + '.NativeHomeActivity')) throw new Error('Unexpected native launcher.');
  const listeners = () => shell('settings', '--user', user, 'get', 'secure', 'enabled_notification_listeners');
  if (opts['notification-listener']) {
    const services = shell('cmd', 'package', 'query-services', '--brief', '--user', user,
      '-a', 'android.service.notification.NotificationListenerService', '-p', pkg);
    if (!hasComponent(services, viewer + '.MediaNotificationListener')) throw new Error('Missing native media listener.');
  }

  const failures = [];
  if (opts['record-audio']) {
    try {
      const result = shell('pm', 'grant', '--user', user, pkg, 'android.permission.RECORD_AUDIO');
      if (result) failures.push('RECORD_AUDIO');
    } catch { failures.push('RECORD_AUDIO'); }
  }
  if (opts['notification-listener'] && !hasComponent(listeners(), viewer + '.MediaNotificationListener')) {
    // Add just this component. Replacing the secure list would revoke other listeners.
    shell('cmd', 'notification', 'allow_listener', listener, user);
    if (!hasComponent(listeners(), viewer + '.MediaNotificationListener')) failures.push('notification listener');
  }
  if (failures.length) throw new Error('Failed media grants for ' + pkg + ': ' + failures.join(', '));
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try { grantMediaAccess(process.argv.slice(2)); }
  catch (error) { console.error(error.cmd ? 'Android media check failed.' : error.message); process.exitCode = 1; }
}
