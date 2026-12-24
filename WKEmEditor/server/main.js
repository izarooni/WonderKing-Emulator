import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { exec } from 'node:child_process';
import { appDir, loadConfig } from './config.js';
import { Workspace } from './workspace.js';
import { Documents, loadModules } from './documents.js';
import { UserError } from './binary.js';

const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.svg': 'image/svg+xml', '.png': 'image/png', '.json': 'application/json' };
const BODY_LIMIT = 128 * 1024 * 1024;

export async function createApp(cfg) {
  const ws = new Workspace(cfg);
  const docs = new Documents(ws, (await loadModules('server/formats')).flat());
  const routes = new Map();
  const app = {
    cfg, ws, docs,
    /** handler({ query, body(): Buffer, json(), req }) returns an object for JSON, or { type, data: Buffer, etag } */
    get: (p, fn) => routes.set(`GET ${p}`, fn),
    post: (p, fn) => routes.set(`POST ${p}`, fn),
  };
  for (const register of await loadModules('server/api')) await register(app);

  app.server = http.createServer(async (req, res) => {
    const send = (status, type, data, headers) => { res.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-cache', 'X-Content-Type-Options': 'nosniff', ...headers }); res.end(req.method === 'HEAD' ? undefined : data); };
    try {
      // only this computer, and only pages of this server: other web sites must not reach the files
      const host = (req.headers.host ?? '').replace(/:\d+$/, '');
      if (host !== 'localhost' && host !== '127.0.0.1') return send(403, 'text/plain', 'forbidden');
      if (req.headers.origin && req.headers.origin !== `http://${req.headers.host}`) return send(403, 'text/plain', 'forbidden');
      const url = new URL(req.url, 'http://localhost');
      if (!url.pathname.startsWith('/api/')) return serveStatic(url.pathname, send);
      if (req.method === 'POST' && req.headers['x-wkem'] !== '1') return send(403, 'text/plain', 'forbidden');
      const fn = routes.get(`${req.method} ${url.pathname}`);
      if (!fn) throw new UserError(`no route ${req.method} ${url.pathname}`, 404);
      const data = req.method === 'POST' ? await readBody(req) : null;
      const out = await fn({
        req, query: Object.fromEntries(url.searchParams), body: () => data,
        json: () => { try { return JSON.parse(data.toString('utf8') || '{}'); } catch { throw new UserError('invalid JSON'); } },
      });
      if (out?.data instanceof Uint8Array) {
        const etag = out.etag && `"${encodeURIComponent(out.etag)}"`;
        if (etag && req.headers['if-none-match'] === etag) return send(304, out.type, undefined, { ETag: etag });
        return send(200, out.type, out.data, { ...(etag && { ETag: etag }), ...out.headers });
      }
      send(200, 'application/json', JSON.stringify(out ?? {}));
    } catch (e) {
      if (!(e instanceof UserError)) console.error(req.method, req.url, e);
      if (!res.headersSent) send(e.status ?? 500, 'application/json', JSON.stringify({ error: e.message }));
    }
  });
  return app;
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const parts = [];
    let size = 0;
    req.on('data', d => { size += d.length; if (size > BODY_LIMIT) { reject(new UserError('too much data', 413)); req.destroy(); } else parts.push(d); });
    req.on('end', () => resolve(Buffer.concat(parts)));
    req.on('error', reject);
  });
}

function serveStatic(pathname, send) {
  const web = path.join(appDir, 'web');
  let rel;
  try { rel = decodeURIComponent(pathname); } catch { return send(400, 'text/plain', 'bad path'); }
  if (rel === '/views.json') { // the shell loads every module in web/views
    return send(200, 'application/json', JSON.stringify(fs.readdirSync(path.join(web, 'views')).filter(x => x.endsWith('.js')).sort()));
  }
  const file = path.join(web, rel === '/' ? 'index.html' : rel);
  if (!file.startsWith(web + path.sep) || !fs.existsSync(file) || !fs.statSync(file).isFile()) return send(404, 'text/plain', 'not found');
  send(200, MIME[path.extname(file)] ?? 'application/octet-stream', fs.readFileSync(file));
}

if (process.argv[1] && path.resolve(process.argv[1]) === path.join(appDir, 'server', 'main.js')) {
  const cfg = loadConfig();
  const arg = process.argv.indexOf('--port');
  if (arg > 0) cfg.port = +process.argv[arg + 1];
  if (process.argv.includes('--dry')) cfg.dry = true; // everything works except save and deploy
  const app = await createApp(cfg);
  const url = `http://localhost:${cfg.port}/`;
  app.server.on('error', e => {
    if (e.code !== 'EADDRINUSE') throw e;
    console.error(`Port ${cfg.port} is in use. The editor may already be running at ${url}`);
    process.exit(1);
  });
  app.server.listen(cfg.port, '127.0.0.1', () => {
    console.log(`WKEm editor: ${url}\n  value folder  ${cfg.valueDir} (${app.ws.encrypted ? 'encrypted' : 'decrypted'})\n  game folder   ${cfg.clientDir}\n  ${app.ws.files.size} files`);
    if (process.argv.includes('--open')) exec(`start "" "${url}"`);
  });
}
