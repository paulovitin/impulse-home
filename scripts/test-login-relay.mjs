import assert from 'node:assert/strict';
import { createHash, randomBytes } from 'node:crypto';
import { handle } from '../relay/lib/relay.mjs';

const data = new Map();
const store = { get: async (k) => data.get(k) ?? null, set: async (k, v, ttl) => { assert.equal(ttl, 600); data.set(k, v); }, delete: async (k) => { data.delete(k); } };
const env = { PUBLIC_URL: 'https://login.example', GOOGLE_CLIENT_ID: 'gid', DROPBOX_APP_KEY: 'did' };
const call = (path, init, e = env) => handle(new Request('https://login.example' + path, init), { env: e, store });
const take = async (key) => (await call('/take', { method: 'POST', body: key })).json();
const hash = (s) => createHash('sha256').update(s).digest('base64url');

const key = randomBytes(32).toString('base64url');
const state = hash(key);
const challenge = hash('verifier');

for (const [p, host, id] of [['g', 'accounts.google.com', 'gid'], ['d', 'www.dropbox.com', 'did']]) {
  const r = await call(`/${p}/${state}/${challenge}`);
  assert.equal(r.status, 302);
  const to = new URL(r.headers.get('location'));
  assert.equal(to.host, host);
  assert.equal(to.searchParams.get('client_id'), id);
  assert.equal(to.searchParams.get('redirect_uri'), 'https://login.example/done');
  assert.equal(to.searchParams.get('state'), state);
  assert.equal(to.searchParams.get('code_challenge'), challenge);
  assert.equal(to.searchParams.get('code_challenge_method'), 'S256');
  assert.equal(to.searchParams.get(p === 'g' ? 'access_type' : 'token_access_type'), 'offline');
  // As Vercel's rewrite hands it over.
  assert.equal((await call(`/api?path=/${p}/${state}/${challenge}`)).headers.get('location'), to.href);
}
assert.equal((await call(`/g/${state}/${challenge}`, {}, { PUBLIC_URL: 'x' })).status, 400, 'a provider without an id');
assert.equal((await call('/g/short/x')).status, 400);
assert.equal((await call(`/constructor/${state}/${challenge}`)).status, 404);

assert.deepEqual(await take(key), { error: 'pending' });
assert.equal((await call(`/done?state=${state}&code=4%2Fabc`)).status, 200);
assert.deepEqual(await take(state), { error: 'pending' }, 'what the QR shows does not open it');
assert.deepEqual(await take(key), { code: '4/abc' });
assert.deepEqual(await take(key), { error: 'pending' }, 'once only');

await call(`/api?path=/done&state=${state}&error=access_denied`);
assert.deepEqual(await take(key), { error: 'denied' });
assert.equal((await call('/take', { method: 'POST', body: 'x' })).status, 400);
const evil = await (await call(`/done?state=${encodeURIComponent('<script>')}&code=1`)).text();
assert.ok(!evil.includes('<script>'));
console.log('login relay: ok');
