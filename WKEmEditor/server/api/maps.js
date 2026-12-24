// Everything about one map in one request, and adding, renaming and deleting maps as a single step.
import fs from 'node:fs';
import { UserError, seal } from '../binary.js';
import { patchRecord, readRecord, recordKey } from '../schema.js';
import { plainName } from '../formats/maps.js';

const NAMES = 'value/basemapdata.dat', MINIMAPS = 'client/MiniMapInfo.dat', LARGE = 500;
const music = JSON.parse(fs.readFileSync(new URL('../data/map-music.json', import.meta.url), 'utf8')).music;
const files = id => ({ data: `value/mapdata_${id}.dat`, spawns: `value/MopRejenData_${id}.dat`, intro: `value/warp_${id}.dat` });
const MAP_FILE = /^value\/mapdata_([1-9]\d*)\.dat$/i;

export default function (app) {
  const { ws, docs } = app;
  const mapIds = () => ws.list().map(f => MAP_FILE.exec(f.path)?.[1]).filter(Boolean).map(Number);
  const idOf = v => { const n = Number(v); if (!Number.isInteger(n) || n < 1 || n > 998) throw new UserError('The id must be a number from 1 to 998'); return n; };
  /** A copy of a parsed file whose tables can be changed */
  const copyOf = p => { const d = docs.open(p); return { ...d, tables: Object.fromEntries(Object.entries(d.tables).map(([k, v]) => [k, v.slice()])) }; };
  const built = (doc, p) => { const b = doc.format.build(doc, p, docs.ctx); doc.format.parse(b, p, docs.ctx); return b; };
  const fullName = (id, name) => `${String(id).padStart(4, '0')}_${plainName(String(name ?? ''))}`;
  const namesDoc = () => { const doc = copyOf(NAMES), t = doc.format.tables[0]; return { doc, t, rows: doc.tables.records, find: id => doc.tables.records.findIndex((r, i) => recordKey(t, r, i, docs.ctx) === id) }; };

  /** [{ id, name, kind, type, width, height, npcs, portals, problem? }] of all maps */
  app.get('/api/maps', () => {
    const names = docs.names('map');
    return [...new Set([...mapIds(), ...Object.keys(names).map(Number).filter(id => id > 0)])].sort((a, b) => a - b).map(id => {
      const p = files(id), out = { id, name: names[id] ?? '' };
      if (!ws.has(p.data)) return { ...out, problem: 'It has a name but no map file' };
      const info = docs.memo(`mapinfo:${id}`, [p.data, p.spawns], () => {
        try {
          const d = docs.open(p.data), { kind, type, width, height } = readRecord(d.format.tables[0], d.tables.map[0], docs.ctx);
          const s = ws.has(p.spawns) ? docs.open(p.spawns) : null;
          return { kind, type, width, height, npcs: s?.tables.spawns.length ?? 0, portals: s?.tables.portals.length ?? 0 };
        } catch (e) { return { problem: e.message }; }
      });
      if (id in names) return { ...out, ...info };
      return { ...out, ...info, problem: info.problem ?? 'It has no name, the server ignores it' };
    });
  });

  /** { id, name, paths, info, lists: { tableId: [values] }, music }. paths.spawns or paths.intro is null if there is no such file */
  app.get('/api/map', ({ query }) => {
    const id = Number(query.id), p = files(id);
    if (!ws.has(p.data)) throw new UserError(`Map ${query.id} has no map file`, 404);
    const paths = { data: ws.check(p.data), spawns: ws.has(p.spawns) ? ws.check(p.spawns) : null, intro: ws.has(p.intro) ? ws.check(p.intro) : null, names: NAMES };
    const lists = {}, limits = {};
    let info;
    for (const path of [paths.data, paths.spawns]) if (path) {
      const doc = docs.open(path), ctx = { ...docs.ctx, doc };
      for (const t of doc.format.tables) {
        const rows = doc.tables[t.id].map(r => readRecord(t, r, ctx));
        if (t.id === 'map') info = rows[0]; else { lists[t.id] = rows; limits[t.id] = t.max; }
      }
    }
    const n = namesDoc(), songs = music[id] ?? 3;
    return { id, name: docs.name('map', id), nameIndex: n.find(id), paths, info, lists, limits, music: [songs].flat().filter(x => x > 0).map(x => `sound/bgm${String(x).padStart(3, '0')}.mp3`) };
  });

  /** The records as hex, for copying: ?path&table&indexes=1,2 */
  app.get('/api/map/records', ({ query }) => {
    const rows = docs.open(query.path).tables[query.table];
    if (!rows) throw new UserError(`${query.path} has no table ${query.table}`);
    return String(query.indexes).split(',').map(i => { if (!rows[i]) throw new UserError(`there is no record ${i}`); return rows[i].toString('hex'); });
  });

  /** Numbers of the pictures maps can use: { opaque: [1, ..], transparent: [..] } */
  app.get('/api/map/pictures', () => {
    const out = { opaque: [], transparent: [] };
    for (const f of ws.list()) { const m = /^picdata\/mappic_(\d+)_([18])b\.dat$/i.exec(f.path); if (m) out[m[2] === '1' ? 'opaque' : 'transparent'].push(+m[1]); }
    for (const a of Object.values(out)) a.sort((x, y) => x - y);
    return out;
  });

  /** { from, id, name, keepNpcs, keepPortals }: a new map which is a copy of another one */
  app.post('/api/map/add', ({ json }) => {
    const { from, id: raw, name, keepNpcs = true, keepPortals = true } = json(), id = idOf(raw), src = files(idOf(from)), dst = files(id);
    if (!plainName(String(name ?? ''))) throw new UserError('The map needs a name');
    if (!ws.has(src.data)) throw new UserError(`Map ${from} doesn't exist`, 404);
    for (const p of Object.values(dst)) if (ws.has(p)) throw new UserError(`The id ${id} is taken: ${p} exists`);
    const n = namesDoc();
    if (n.find(id) >= 0) throw new UserError(`The id ${id} is taken by ${docs.name('map', id)}`);

    const data = Buffer.from(ws.read(src.data));
    data.writeInt32LE(id, 8);
    const changes = [{ path: dst.data, data: seal(data) }];
    const spawnPath = ws.has(src.spawns) ? src.spawns : null;
    if (spawnPath) {
      const doc = copyOf(spawnPath);
      doc.head = Buffer.from(doc.head);
      doc.head.writeUInt16LE(id, 5);
      if (!keepNpcs) doc.tables.spawns = [];
      if (!keepPortals) doc.tables.portals = [];
      if (!keepNpcs && !keepPortals) doc.tables.effects = [];
      changes.push({ path: dst.spawns, data: built(doc, dst.spawns) });
    } else {
      const b = Buffer.alloc(15);
      b[4] = 9; b.writeUInt16LE(id, 5);
      changes.push({ path: dst.spawns, data: seal(b) });
    }
    if (ws.has(src.intro)) {
      const b = Buffer.from(ws.read(src.intro));
      b.writeInt32LE(id, 4);
      changes.push({ path: dst.intro, data: b });
    }
    const old = n.find(+from), base = old >= 0 ? n.rows[old] : Buffer.alloc(n.t.size);
    const rec = patchRecord(n.t, Buffer.from(base), { id, name: fullName(id, name), kind: data.readInt32LE(12) }, docs.ctx);
    const at = n.rows.findIndex((r, i) => recordKey(n.t, r, i, docs.ctx) > id);
    n.rows.splice(at < 0 ? n.rows.length : at, 0, rec);
    changes.push({ path: NAMES, data: built(n.doc, NAMES) });
    if (ws.has(MINIMAPS)) {
      const doc = copyOf(MINIMAPS), rows = doc.tables.records, find = k => rows.findIndex(r => r.readInt32LE(0) === k);
      // the large picture of map N is record N + 500, which doesn't exist for maps from 500 on
      for (const add of id < LARGE && from < LARGE ? [0, LARGE] : [0]) {
        const a = find(+from + add), b = find(id + add);
        if (a < 0 || b < 0 || rows[b].readInt32LE(8)) continue;
        const r = Buffer.from(rows[a]);
        r.writeInt32LE(id + add, 0);
        rows[b] = r;
      }
      changes.push({ path: MINIMAPS, data: built(doc, MINIMAPS) });
    }
    ws.commit(`Add map ${id} ${name}`, changes);
    return { id };
  });

  /** { id, name } */
  app.post('/api/map/rename', ({ json }) => {
    const { id: raw, name } = json(), id = idOf(raw), n = namesDoc(), i = n.find(id);
    if (!plainName(String(name ?? ''))) throw new UserError('The map needs a name');
    const rec = patchRecord(n.t, i >= 0 ? n.rows[i] : Buffer.alloc(n.t.size), { id, name: fullName(id, name) }, docs.ctx);
    if (i >= 0) n.rows[i] = rec;
    else { const at = n.rows.findIndex((r, k) => recordKey(n.t, r, k, docs.ctx) > id); n.rows.splice(at < 0 ? n.rows.length : at, 0, rec); }
    return { changed: ws.commit(`Rename map ${id}`, [{ path: NAMES, data: built(n.doc, NAMES) }]) };
  });

  /** { id }: its files and its name. Portals and quests which lead there stay as they are */
  app.post('/api/map/delete', ({ json }) => {
    const id = idOf(json().id), n = namesDoc(), i = n.find(id);
    const changes = Object.values(files(id)).filter(p => ws.has(p)).map(path => ({ path, data: null }));
    if (i >= 0) { n.rows.splice(i, 1); changes.push({ path: NAMES, data: built(n.doc, NAMES) }); }
    if (!changes.length) throw new UserError(`Map ${id} doesn't exist`, 404);
    if (ws.has(MINIMAPS)) { // a record of an id without a map has only the id and a 1
      const doc = copyOf(MINIMAPS), rows = doc.tables.records;
      for (const k of id < LARGE ? [id, id + LARGE] : [id]) {
        const at = rows.findIndex(r => r.readInt32LE(0) === k);
        if (at < 0) continue;
        rows[at] = Buffer.alloc(rows[at].length);
        rows[at].writeInt32LE(k, 0);
        rows[at].writeInt32LE(1, 4);
      }
      changes.push({ path: MINIMAPS, data: built(doc, MINIMAPS) });
    }
    return { changed: ws.commit(`Delete map ${id} ${docs.name('map', id)}`, changes) };
  });
}
