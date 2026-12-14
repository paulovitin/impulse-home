// Exercise only the local validation steps. No download, release or deployment.
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

function step(workflow, name) {
  const text = readFileSync('.github/workflows/' + workflow + '.yml', 'utf8').replaceAll('\r\n', '\n');
  const start = text.indexOf('      - name: ' + name);
  assert(start >= 0, name);
  const block = text.slice(start).split('\n      - ')[0].split('run: |\n')[1];
  assert(block, name);
  return block.replace(/^          /gm, '');
}

const dir = mkdtempSync(join(tmpdir(), 'workflow-test-'));
const output = join(dir, 'result');
const failures = [];
function run(script, env) {
  writeFileSync(output, '');
  const result = spawnSync('bash', ['-e', '-c', script], {
    cwd: dir, env: {PATH: process.env.PATH, GITHUB_OUTPUT: output, ...env}, encoding: 'utf8',
  });
  if (result.error) throw result.error;
  return [result.status, readFileSync(output, 'utf8')];
}

try {
  const version = step('release', 'Work out the version');
  for (const [tag, code] of [['v1.2.8', 10208], ['v1.3.0', 10300], ['v0.1.0', 100],
    ['v1.2.8-preview.1', 10208], ['v214748.36.47', 2147483647],
    ...['v0.0.0', 'v1.2.100', 'v1.100.0', 'v1.2.08', 'v01.0.1', '1.2.3',
      'v1.02.3', 'v214748.36.48', 'v18446744073709551616.0.1', 'v3.2.1-bad!'].map(tag => [tag, null])]) {
    const [status, text] = run(version, {GITHUB_REF_NAME: tag});
    const channel = tag.includes('-') ? 'preview' : 'stable';
    if (code === null ? status === 0 || text : status !== 0 ||
      text !== 'version=' + tag.slice(1) + '\ncode=' + code + '\nchannel=' + channel + '\n') failures.push(tag);
  }

  const fetch = step('ci', 'Fetch the asset bundle');
  for (const [token, exit, expected] of [['', 9, 0], ['fixture', 0, 0], ['fixture', 9, 9]]) {
    const [status, text] = run('node() { echo "$1" >> "$GITHUB_OUTPUT"; return "$STUB_EXIT"; }\n' + fetch,
      {GH_TOKEN: token, STUB_EXIT: String(exit)});
    if (status !== expected || text !== (token ? 'scripts/fetch-assets.mjs\n' : '')) failures.push('fetch ' + exit);
  }
  const tools = step('release', 'Locate Android build tools');
  const sdk = join(dir, 'test sdk');
  const install = (version, names) => {
    const folder = join(sdk, 'build-tools', version);
    mkdirSync(folder, {recursive: true});
    for (const name of names) writeFileSync(join(folder, name), '', {mode: 0o755});
    return folder;
  };
  const locate = () => run(tools, {ANDROID_HOME: sdk, GITHUB_ENV: output});
  install('37.0.0', ['apksigner']);
  install('38.0.0', ['zipalign']);
  assert.notEqual(locate()[0], 0);
  install('35.0.9', ['zipalign', 'apksigner']);
  const expected = install('35.0.10', ['zipalign', 'apksigner']);
  assert.deepEqual(locate(), [0, 'ANDROID_BT=' + expected + '/\n']);
  assert.deepEqual(failures, []);
} finally {
  rmSync(dir, {recursive: true, force: true});
}
