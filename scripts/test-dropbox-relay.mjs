import assert from 'node:assert/strict';
import { codeOk, createStore } from '../relay/dropbox-pair.mjs';

const code = 'AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-';
const session = 'abcdefghijklmnop';
assert.equal(codeOk(' ' + code + '\n'), code);
assert.equal(codeOk('curto'), '');
assert.equal(codeOk(code + '<script>'), '');

const store = createStore(1000);
assert.equal(store.put(session, 'curto', 0), false);
assert.equal(store.put('short', code, 0), false);
assert.equal(store.put(session, code, 0), true);
assert.equal(store.take(session, 500), code);
assert.equal(store.take(session, 500), '');

assert.equal(store.put(session, code, 0), true);
assert.equal(store.take(session, 1001), '');
