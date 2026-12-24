// Textures as PNG and as raw pixels, and the sound effects.
import { UserError } from '../binary.js';
import { pictureUsers } from '../picture-users.js';
import { alternatives, blank, crop, decode, encode, pictureInfo, png, shrink } from '../images.js';

/** mappic_12_8b.dat -> mappic_12 */
const baseName = p => /([^/]+?)(_\d+b|_op)?\.dat$/i.exec(p)?.[1].toLowerCase();

export default function (app) {
  const { ws, docs } = app;
  const path = q => { if (!q.path) throw new UserError('path is missing'); return q.path; };
  /** format: another 16 bit format than the usual one of this file */
  const infoOf = (p, format) => {
    const i = pictureInfo(p, ws.read(p).length);
    if (!i) throw new UserError(`${p} is not a picture`, 415);
    if (!format || format === i.format) return i;
    if (!alternatives(i).includes(format)) throw new UserError(`${p} can't be shown as ${format}`);
    return { ...i, format };
  };
  /** Rectangle x, y, w, h of the query, the whole picture by default */
  const rect = (q, i) => {
    const n = (k, d) => q[k] === undefined || q[k] === '' ? d : +q[k];
    const x = n('x', 0), y = n('y', 0), w = n('w', i.width - x), h = n('h', i.height - y);
    if (![x, y, w, h].every(Number.isInteger) || x < 0 || y < 0 || w < 1 || h < 1 || x + w > i.width || y + h > i.height) {
      throw new UserError(`the rectangle is outside of the picture, which has ${i.width} x ${i.height} pixels`);
    }
    return { x, y, w, h };
  };
  const pixels = (q, i, r) => {
    const all = decode(ws.read(q.path), i);
    return r.w === i.width && r.h === i.height ? all : crop(all, i.width, r.x, r.y, r.w, r.h);
  };

  app.get('/api/pics', () => ws.list().map(f => ({ ...f, ...pictureInfo(f.path, f.size) })).filter(f => f.width));
  app.get('/api/picinfo', ({ query }) => { const i = infoOf(path(query)); return { path: query.path, ...i, formats: alternatives(i) }; });

  /** What a picture is used for: [{ type, id, x, y, w, h }], the rectangle only where an object has exactly one */
  let users = null, revision = -1;
  const usersNow = () => { if (revision !== ws.revision) { users = pictureUsers(docs); revision = ws.revision; } return users; };
  app.get('/api/picusers', ({ query }) => {
    const name = baseName(path(query));
    return usersNow().get(name) ?? [];
  });

  /** Pictures of objects whose name contains q */
  app.get('/api/picsearch', ({ query }) => {
    const q = (query.q ?? '').trim().toLowerCase(), names = new Set();
    if (!q) return [];
    for (const [picture, list] of usersNow()) if (list.some(u => docs.name(u.type, u.id).toLowerCase().includes(q))) names.add(picture);
    return ws.list().filter(f => f.path.startsWith('picdata/') && names.has(baseName(f.path))).map(f => f.path);
  });

  /** PNG. ?path &format &x&y&w&h &max: shrink to at most this many pixels per side */
  app.get('/api/pic', async ({ query: q, req }) => {
    const i = infoOf(path(q), q.format), r = rect(q, i), etag = [ws.version(q.path), i.format, ...Object.values(r), q.max].join('-');
    if (req.headers['if-none-match'] === `"${encodeURIComponent(etag)}"`) return { type: 'image/png', data: Buffer.alloc(0), etag };
    let out = { rgba: pixels(q, i, r), width: r.w, height: r.h };
    if (+q.max > 0) out = shrink(out.rgba, out.width, out.height, +q.max);
    return { type: 'image/png', data: await png(out.rgba, out.width, out.height), etag };
  });

  /** uint32 width, uint32 height, RGBA. The exact values, which a canvas would change where a pixel is half transparent */
  app.get('/api/pixels', ({ query: q }) => {
    const i = infoOf(path(q), q.format), r = rect(q, i), head = Buffer.alloc(8);
    head.writeUInt32LE(r.w, 0); head.writeUInt32LE(r.h, 4);
    return { type: 'application/octet-stream', data: Buffer.concat([head, pixels(q, i, r)]) };
  });

  /** Body: RGBA for the rectangle x, y, w, h. A file that doesn't exist yet is created with ?size=512 or 512x256 */
  app.post('/api/pic', ({ query: q, body }) => {
    const p = ws.check(path(q)), exists = ws.has(p);
    let i, old;
    if (exists) { old = ws.read(p); i = infoOf(p, q.format); }
    else {
      const [w, h = w] = String(q.size ?? '512').split('x').map(Number);
      i = pictureInfo(p, w * h * (/_8b\.dat$/i.test(p) ? 1 : /_1b\.dat$/i.test(p) ? 0.5 : 2));
      if (!i || i.width !== w || i.height !== h) throw new UserError(`${p} can't have ${w} x ${h} pixels. Use 32, 64, 128, 256, 512, 1024 or 2048, or half of it as height`);
      old = blank(i);
    }
    const r = rect(q, i), rgba = body();
    const data = rgba.length ? encode(old, i, rgba, r.x, r.y, r.w, r.h) : old;
    return { changed: ws.commit(q.label || `${exists ? 'Edit' : 'Add'} picture ${p.split('/').pop()}`, [{ path: p, data }]) };
  });
}
