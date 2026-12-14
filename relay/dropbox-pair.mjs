// The phone and the car are not on the same network. The phone, on its own internet, pastes the
// Dropbox code here. The car picks that code up on its own internet and exchanges it. This process
// never sees the PKCE verifier or the refresh token, and it does not log the code or the session.

import { createServer } from 'node:http';
import { pathToFileURL } from 'node:url';

const TTL_MS = 10 * 60 * 1000;

export function sessionOk(s) {
  return typeof s === 'string' && /^[A-Za-z0-9_-]{16,128}$/.test(s);
}

export function codeOk(raw) {
  if (typeof raw !== 'string') return '';
  const s = raw.trim().replace(/[ \n\r\t]/g, '');
  if (s.length < 20 || s.length > 200 || !/^[A-Za-z0-9_-]+$/.test(s)) return '';
  return s;
}

export function createStore(ttlMs = TTL_MS) {
  const items = new Map();
  return {
    put(session, code, now) {
      const clean = codeOk(code);
      if (!sessionOk(session) || !clean) return false;
      items.set(session, { code: clean, at: now });
      return true;
    },
    take(session, now) {
      if (!sessionOk(session)) return '';
      const item = items.get(session);
      if (!item) return '';
      items.delete(session);
      if (now - item.at > ttlMs) return '';
      return item.code;
    },
  };
}

function tokenOk(s, min, max) {
  return typeof s === 'string' && s.length >= min && s.length <= max && /^[A-Za-z0-9_-]+$/.test(s);
}

function page(session, challenge, appKey) {
  const ready = sessionOk(session) && tokenOk(challenge, 43, 128) && tokenOk(appKey, 8, 128);
  const auth = ready
    ? 'https://www.dropbox.com/oauth2/authorize?client_id=' + appKey
      + '&response_type=code&token_access_type=offline&code_challenge_method=S256&code_challenge=' + challenge
      + '&scope=' + encodeURIComponent('files.content.write files.content.read')
    : '';
  const link = auth ? '<a href="' + auth + '">Abrir Dropbox</a>' : '<p>Este endereço não serve.</p>';
  return '<!DOCTYPE html><meta name="viewport" content="width=device-width,initial-scale=1">'
    + '<title>Impulse Home</title><style>body{font:18px sans-serif;margin:24px}'
    + 'a,button{display:block;margin:16px 0;font-size:18px}'
    + 'textarea{width:100%;height:6em;font:16px monospace}</style>'
    + '<h1>Dropbox</h1>'
    + '<p>Use a internet deste celular. A rede do carro não entra nisso.</p>'
    + '<p>1. Abra o Dropbox e permita o acesso.</p>'
    + link
    + '<p>2. Copie o código longo e cole aqui.</p>'
    + '<form id="f"><textarea name="code" autocapitalize="off" autocomplete="off" spellcheck="false"></textarea>'
    + '<button type="submit">Enviar ao carro</button><p id="m"></p></form>'
    + '<script>document.getElementById("f").addEventListener("submit",function(ev){ev.preventDefault();'
    + 'var code=new FormData(ev.target).get("code")||"";var m=document.getElementById("m");'
    + 'fetch(location.pathname,{method:"POST",headers:{"Content-Type":"application/x-www-form-urlencoded"},'
    + 'body:"code="+encodeURIComponent(code)}).then(function(r){if(!r.ok)throw new Error();'
    + 'document.body.innerHTML="<p>Pode voltar ao carro. Ele precisa da internet dele nos próximos minutos, não da mesma rede deste celular.</p>";})'
    + '.catch(function(){m.textContent="Esse código não serve. Cole de novo.";});});</script>';
}

function send(res, status, type, body) {
  const bytes = Buffer.from(body);
  res.writeHead(status, {
    'Content-Type': type,
    'Content-Length': bytes.length,
    'Cache-Control': 'no-store',
    'Connection': 'close',
  });
  res.end(bytes);
}

export function handle(store, req, res, now = Date.now()) {
  const host = req.url || '/';
  const q = host.indexOf('?');
  const path = q < 0 ? host : host.slice(0, q);
  const query = new URLSearchParams(q < 0 ? '' : host.slice(q + 1));
  const kind = path.startsWith('/p/') ? 'p' : path.startsWith('/c/') ? 'c' : '';
  const session = kind ? path.slice(3) : '';
  if (!kind || !sessionOk(session)) {
    send(res, 404, 'text/plain; charset=utf-8', 'Not found');
    return;
  }
  if (req.method === 'GET' && kind === 'p') {
    send(res, 200, 'text/html; charset=utf-8', page(session, query.get('c') || '', query.get('k') || ''));
    return;
  }
  if (req.method === 'POST' && kind === 'p') {
    const chunks = [];
    let size = 0;
    req.on('data', (buf) => {
      size += buf.length;
      if (size <= 2000) chunks.push(buf);
    });
    req.on('end', () => {
      if (size > 2000) {
        send(res, 400, 'text/plain; charset=utf-8', 'Esse código não serve.');
        return;
      }
      const params = new URLSearchParams(Buffer.concat(chunks).toString('utf8'));
      if (!store.put(session, params.get('code') || '', now)) {
        send(res, 400, 'text/plain; charset=utf-8', 'Esse código não serve.');
        return;
      }
      send(res, 204, 'text/plain; charset=utf-8', '');
    });
    return;
  }
  if (req.method === 'GET' && kind === 'c') {
    const code = store.take(session, now);
    if (!code) {
      send(res, 204, 'text/plain; charset=utf-8', '');
      return;
    }
    send(res, 200, 'text/plain; charset=utf-8', code);
    return;
  }
  send(res, 404, 'text/plain; charset=utf-8', 'Not found');
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isMain) {
  const store = createStore();
  const port = Number(process.env.PORT) || 8787;
  const server = createServer((req, res) => handle(store, req, res));
  server.listen(port, '0.0.0.0', () => {
    process.stdout.write('dropbox pair listening\n');
  });
}
