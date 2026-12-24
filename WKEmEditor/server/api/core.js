import { UserError, hasChecksum, seal } from '../binary.js';
import { pictureInfo } from '../images.js';

export default function (app) {
  const { ws, docs } = app;
  const need = (o, ...names) => names.map(n => { if (o[n] === undefined || o[n] === '') throw new UserError(`${n} is missing`); return o[n]; });

  // ---- files
  app.get('/api/files', () => ws.list().map(f => {
    const fmt = docs.formatOf(f.path), pic = !fmt && pictureInfo(f.path, f.size);
    return { ...f, format: fmt?.id ?? (pic ? 'picture' : null), title: fmt?.title ?? null, category: fmt?.category ?? (pic ? 'Pictures' : null) };
  }));
  app.get('/api/status', () => ws.status());
  app.get('/api/config', () => ({ valueDir: app.cfg.valueDir, clientDir: app.cfg.clientDir, workDir: app.cfg.workDir }));
  app.get('/api/raw', ({ query }) => {
    const [p] = need(query, 'path'), b = ws.read(p);
    return { type: 'application/octet-stream', data: b, etag: ws.version(p), headers: { 'Content-Disposition': `attachment; filename="${encodeURIComponent(p.split('/').pop())}"` } };
  });
  /** ?path&offset&length as hex, for the hex editor */
  app.get('/api/hex', ({ query }) => {
    const [p] = need(query, 'path'), b = ws.read(p), o = Math.max(0, +query.offset || 0);
    return { size: b.length, offset: o, hex: b.toString('hex', o, Math.min(b.length, o + Math.min(65536, +query.length || 4096))), checksum: hasChecksum(b) };
  });
  /** Replaces or creates a whole file. ?decode=1: the bytes come from the game's value folder (XOR 0xC5) */
  app.post('/api/raw', ({ query, body }) => {
    const [p] = need(query, 'path');
    let b = body();
    if (query.decode === '1') b = Buffer.from(b.map(x => x ^ 0xC5));
    if (!b.length) throw new UserError('the file is empty');
    const fmt = docs.formatOf(p);
    if (fmt) try { fmt.parse(b, p, docs.ctx); } catch (e) { throw new UserError(`This isn't a valid ${fmt.title} file: ${e.message}`); }
    return { changed: ws.commit(`${ws.has(p) ? 'Replace' : 'Add'} ${p}`, [{ path: p, data: b }]) };
  });
  /** { op: 'copy'|'rename'|'delete', paths: [..], to } */
  app.post('/api/file', ({ json }) => {
    const { op, paths, to } = json();
    if (!Array.isArray(paths) || !paths.length) throw new UserError('paths is missing');
    if (op === 'delete') return { changed: ws.commit(`Delete ${paths.length === 1 ? paths[0] : paths.length + ' files'}`, paths.map(p => ({ path: p, data: null }))) };
    if (paths.length !== 1 || !to) throw new UserError('one path and a new name are needed');
    if (ws.has(to) && to.toLowerCase() !== paths[0].toLowerCase()) throw new UserError(`${to} already exists`);
    const data = ws.read(paths[0]);
    if (op === 'copy') return { changed: ws.commit(`Copy ${paths[0]} to ${to}`, [{ path: to, data }]) };
    if (op === 'rename') return { changed: ws.commit(`Rename ${paths[0]} to ${to}`, [{ path: paths[0], data: null }, { path: to, data }]) };
    throw new UserError(`unknown operation ${op}`);
  });
  app.post('/api/checksum', ({ json }) => {
    const [p] = need(json(), 'path');
    return { changed: ws.commit(`Correct the checksum of ${p}`, [{ path: p, data: seal(Buffer.from(ws.read(p))) }]) };
  });

  // ---- records
  app.get('/api/doc', ({ query }) => docs.describe(need(query, 'path')[0]));
  app.get('/api/rows', ({ query }) => docs.rows(need(query, 'path')[0], query.table, {
    q: query.q, cols: query.cols === '*' ? '*' : query.cols?.split(','), offset: +query.offset || 0, limit: query.limit ? +query.limit : undefined, hex: query.hex === '1',
  }));
  app.get('/api/row', ({ query }) => docs.row(need(query, 'path')[0], query.table, +query.index));
  /** { label, batch: [{ path, ops }] } or { label, path, ops }, see Documents.edit */
  app.post('/api/edit', ({ json }) => { const b = json(); return docs.edit(b.batch ?? [{ path: b.path, ops: b.ops, seal: b.seal }], b.label); });
  app.get('/api/names', ({ query }) => Object.fromEntries((query.types ?? 'map,npc,item,skill,quest,pet').split(',').map(t => [t, docs.names(t)])));
  app.get('/api/refs', ({ query }) => { const [type, id] = need(query, 'type', 'id'); return docs.refs(type, +id); });

  // ---- history, saving, deploying
  app.post('/api/undo', () => ws.undo() ?? {});
  app.post('/api/redo', () => ws.redo() ?? {});
  app.post('/api/revert', ({ json }) => ({ changed: ws.revert(json().paths ?? ws.status().dirty.map(x => x.path)) }));
  app.post('/api/save', () => ({ saved: ws.save() }));
  app.get('/api/deploy', () => ws.deployPlan());
  app.post('/api/deploy', ({ json }) => ({ deployed: ws.deploy(json().paths) }));
}
