// The page behind the car's QR code. It sends the phone to Google's or Dropbox's own sign-in and
// keeps the one-time code that comes back until the car takes it (10 minutes at most).
//
// The code alone opens nothing: exchanging it needs a verifier (PKCE) that never leaves the car.
// No token, password, video or trip passes here. See docs/features/trips-and-recordings.md.
import { createHash } from 'node:crypto';

const KEY = /^[A-Za-z0-9_-]{43}$/; // 32 bytes, base64url
const TTL_S = 600;

const sha = (s) => createHash('sha256').update(s).digest('base64url');

const PROVIDERS = {
  g: (env) => env.GOOGLE_CLIENT_ID && ['https://accounts.google.com/o/oauth2/v2/auth', {
    client_id: env.GOOGLE_CLIENT_ID,
    scope: 'https://www.googleapis.com/auth/drive.file',
    access_type: 'offline',
    // Without it a second sign-in brings no refresh token.
    prompt: 'consent',
  }],
  d: (env) => env.DROPBOX_APP_KEY && ['https://www.dropbox.com/oauth2/authorize', {
    client_id: env.DROPBOX_APP_KEY,
    token_access_type: 'offline',
  }],
};

const HEADERS = {
  'Cache-Control': 'no-store',
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Robots-Tag': 'noindex',
};

function page(title, text, status = 200) {
  return new Response(`<!doctype html><html lang="pt-BR"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${title}</title>
<style>body{margin:0;min-height:100vh;display:grid;place-content:center;text-align:center;font:18px/1.5 system-ui;background:#10181f;color:#e9eff4;padding:24px;box-sizing:border-box}h1{font-size:28px;margin:0 0 8px}p{margin:0;color:#a9b8c4}</style>
<h1>${title}</h1><p>${text}</p></html>`, {
    status,
    headers: { ...HEADERS, 'Content-Type': 'text/html; charset=utf-8', 'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'" },
  });
}

const json = (body, status = 200) => new Response(JSON.stringify(body), {
  status, headers: { ...HEADERS, 'Content-Type': 'application/json' },
});

/**
 * {@code store}: get / set(key, value, ttlSeconds) / delete.
 *
 *   GET  /g/STATE/CHALLENGE, /d/…   the QR code: on to the provider
 *   GET  /done?state&code|error     the provider sends the phone back
 *   POST /take   body: KEY          the car; STATE is the hash of KEY, so the QR does not give it away
 */
export async function handle(request, { env, store }) {
  const url = new URL(request.url);
  const [route, state, challenge] = (url.searchParams.get('path') || url.pathname).split('/').filter(Boolean);

  if (request.method === 'GET' && Object.hasOwn(PROVIDERS, route || '')) {
    const provider = PROVIDERS[route](env);
    if (!provider || !KEY.test(state || '') || !KEY.test(challenge || '')) return page('Código inválido', 'Abra um novo código no carro.', 400);
    const to = new URL(provider[0]);
    for (const [k, v] of Object.entries({
      ...provider[1],
      response_type: 'code',
      redirect_uri: env.PUBLIC_URL + '/done',
      state,
      code_challenge: challenge,
      code_challenge_method: 'S256',
    })) to.searchParams.set(k, v);
    return new Response(null, { status: 302, headers: { ...HEADERS, Location: to.href } });
  }

  if (request.method === 'GET' && route === 'done') {
    const back = url.searchParams.get('state') || '';
    const code = url.searchParams.get('code') || '';
    if (!KEY.test(back) || code.length > 2048) return page('Código inválido', 'Abra um novo código no carro.', 400);
    await store.set(back, code ? { code } : { error: 'denied' }, TTL_S);
    return code ? page('Pronto', 'Pode voltar ao carro.') : page('Não conectado', 'O acesso foi recusado.');
  }

  if (request.method === 'POST' && route === 'take') {
    const key = (await request.text()).trim();
    if (!KEY.test(key)) return json({ error: 'bad_key' }, 400);
    const at = sha(key);
    const found = await store.get(at);
    if (!found) return json({ error: 'pending' });
    await store.delete(at);
    return json(found);
  }

  return page('Impulse', 'Nada por aqui.', 404);
}
