// Connects files with formats: parsed documents, record operations, names of ids and where ids are used.
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { appDir } from './config.js';
import { UserError, seal } from './binary.js';
import { fieldsOf, newRecord, patchRecord, readRecord, readField, recordKey, recordLabel } from './schema.js';

export async function loadModules(dir) {
  const out = [];
  for (const f of fs.readdirSync(path.join(appDir, dir)).filter(x => x.endsWith('.js')).sort()) {
    out.push((await import(pathToFileURL(path.join(appDir, dir, f)))).default);
  }
  return out.filter(Boolean);
}

export class Documents {
  constructor(ws, formats) {
    this.ws = ws;
    this.formats = formats;
    this.docs = new Map();
    this.derived = new Map();
    this.ctx = { ws, docs: this, name: (type, id) => this.name(type, id) };
  }

  formatOf(p) {
    const rel = p.toLowerCase();
    return this.formats.find(f => [f.match].flat().some(m => m instanceof RegExp ? m.test(p) : m.toLowerCase() === rel)) ?? null;
  }
  /** Parsed file, cached until it changes: { path, format, tables: { id: [Buffer] }, ... } */
  open(p) {
    p = this.ws.check(p);
    const k = p.toLowerCase(), version = this.ws.version(p);
    const hit = this.docs.get(k);
    if (hit?.version === version) { this.docs.delete(k); this.docs.set(k, hit); return hit.doc; }
    const format = this.formatOf(p);
    if (!format) throw new UserError(`${p} has no known format, use the hex editor`, 415);
    const doc = format.parse(this.ws.read(p), p, this.ctx);
    doc.path = p;
    doc.format = format;
    this.docs.set(k, { version, doc });
    if (this.docs.size > 600) this.docs.delete(this.docs.keys().next().value);
    return doc;
  }
  table(doc, id) {
    const t = doc.format.tables.find(x => x.id === (id ?? doc.format.tables[0].id));
    if (!t) throw new UserError(`${doc.path} has no table ${id}`);
    return t;
  }
  /** Caches something computed from files until one of them changes */
  memo(key, paths, compute) {
    const version = paths.map(p => this.ws.has(p) ? this.ws.version(p) : '-').join('|');
    const hit = this.derived.get(key);
    if (hit?.version === version) return hit.value;
    const value = compute();
    this.derived.set(key, { version, value });
    return value;
  }

  // ---- operations
  /**
   * batch: [{ path, ops }]. ops:
   *   { op:'set', table, index | key, values }           values: field name -> value
   *   { op:'insert', table, index?, records: [{ hex?, values? }] }   at the end without index
   *   { op:'delete', table, indexes }
   *   { op:'move', table, index, to }
   *   { op:'bytes', offset, remove, hex }                 raw bytes of the file, only alone
   * seal: true next to the ops corrects the checksum after changing bytes
   */
  edit(batch, label) {
    const changes = [], results = [];
    for (const { path: p, ops, seal: sealed } of batch) {
      if (!Array.isArray(ops) || !ops.length) throw new UserError('no operations given');
      if (ops.some(o => o.op === 'bytes')) {
        let b = this.ws.read(p);
        for (const o of ops) {
          if (o.op !== 'bytes') throw new UserError('byte operations can\'t be mixed with others');
          const ins = Buffer.from(o.hex ?? '', 'hex'), remove = o.remove ?? ins.length;
          if (!(o.offset >= 0 && remove >= 0 && o.offset + remove <= b.length)) throw new UserError('offset is outside of the file');
          b = Buffer.concat([b.subarray(0, o.offset), ins, b.subarray(o.offset + remove)]);
        }
        changes.push({ path: p, data: sealed && b.length > 4 ? seal(Buffer.from(b)) : b });
        results.push({ path: p });
        continue;
      }
      const old = this.open(p);
      const doc = { ...old, tables: Object.fromEntries(Object.entries(old.tables).map(([k, v]) => [k, v.slice()])) };
      const inserted = [];
      for (const o of ops) this.applyOp(doc, o, inserted);
      const data = doc.format.build(doc, p, this.ctx);
      doc.format.parse(data, p, this.ctx); // refuses to stage something that can't be opened again
      changes.push({ path: p, data });
      results.push({ path: p, inserted });
    }
    const changed = this.ws.commit(label || 'Edit', changes);
    return { changed, results };
  }
  applyOp(doc, o, inserted) {
    const t = this.table(doc, o.table), rows = doc.tables[t.id], ctx = { ...this.ctx, doc };
    const at = i => { if (!Number.isInteger(i) || i < 0 || i >= rows.length) throw new UserError(`${t.title}: there is no record ${i}`); return i; };
    if (o.op === 'set') {
      const i = o.index ?? rows.findIndex((r, n) => recordKey(t, r, n, ctx) === o.key);
      rows[at(i)] = patchRecord(t, rows[i], o.values, ctx);
    } else if (o.op === 'insert') {
      if (t.single || t.fixed) throw new UserError(`${t.title}: the number of records is fixed`);
      const i = o.index ?? rows.length;
      if (!(i >= 0 && i <= rows.length)) throw new UserError(`invalid position ${i}`);
      const add = (o.records ?? [{}]).map(r => {
        let rec = r.hex !== undefined ? Buffer.from(r.hex, 'hex') : newRecord(t, rows, ctx);
        if (r.hex !== undefined && (rec.length * 2 !== r.hex.length || t.size && rec.length !== t.size)) {
          throw new UserError(`${t.title}: the copied record has ${rec.length} bytes, needs ${t.size}`);
        }
        return r.values ? patchRecord(t, rec, r.values, ctx) : rec;
      });
      if (t.max && rows.length + add.length > t.max) throw new UserError(`${t.title}: the limit is ${t.max}`);
      rows.splice(i, 0, ...add);
      add.forEach((_, n) => inserted.push(i + n));
    } else if (o.op === 'delete') {
      if (t.single || t.fixed) throw new UserError(`${t.title}: the number of records is fixed`);
      const gone = new Set(o.indexes.map(at));
      doc.tables[t.id] = rows.filter((_, i) => !gone.has(i));
    } else if (o.op === 'move') {
      const [r] = rows.splice(at(o.index), 1);
      rows.splice(Math.max(0, Math.min(rows.length, o.to)), 0, r);
    } else throw new UserError(`unknown operation ${o.op}`);
  }

  // ---- reading
  describe(p) {
    const f = this.formatOf(p);
    if (!f) return { path: p, format: null, size: this.ws.read(p).length };
    const doc = this.open(p);
    return {
      path: doc.path, format: f.id, title: f.title, help: f.help,
      tables: f.tables.map(t => ({
        id: t.id, title: t.title, single: !!t.single, fixed: !!t.fixed, size: t.size, max: t.max, help: t.help, count: doc.tables[t.id].length,
        columns: t.columns ?? (typeof t.fields === 'function' ? [] : (t.fields ?? []).filter(x => !['list', 'hex'].includes(x.type) && !x.array).slice(0, 8).map(x => x.name)),
        fields: typeof t.fields === 'function' ? null : t.fields?.map(clientField),
      })),
    };
  }
  row(p, tableId, index) {
    const doc = this.open(p), t = this.table(doc, tableId), ctx = { ...this.ctx, doc };
    const rec = doc.tables[t.id][index];
    if (!rec) throw new UserError(`${t.title}: there is no record ${index}`, 404);
    return {
      path: doc.path, table: t.id, index, key: recordKey(t, rec, index, ctx), label: recordLabel(t, rec, index, ctx),
      values: readRecord(t, rec, ctx), fields: fieldsOf(t, rec, ctx).map(clientField), hex: rec.toString('hex'),
    };
  }
  rows(p, tableId, { q = '', cols, offset = 0, limit = 1e9, hex = false } = {}) {
    const doc = this.open(p), t = this.table(doc, tableId), ctx = { ...this.ctx, doc };
    const needle = q.trim().toLowerCase(), out = [];
    let total = 0;
    doc.tables[t.id].forEach((rec, index) => {
      const key = recordKey(t, rec, index, ctx), label = recordLabel(t, rec, index, ctx);
      if (needle && !(String(key) === needle || label.toLowerCase().includes(needle))) return;
      if (total++ < offset || out.length >= limit) return;
      const row = { index, key, label };
      if (cols) { row.values = {}; for (const f of fieldsOf(t, rec, ctx)) if (cols === '*' || cols.includes(f.name)) row.values[f.name] = readField(f, rec); }
      if (hex) row.hex = rec.toString('hex');
      out.push(row);
    });
    return { path: doc.path, table: t.id, total, rows: out };
  }

  // ---- names: a format with names: { type: 'item', table?: 'records' } gives the ids of that type their names
  names(type) {
    const f = this.formats.find(x => x.names?.type === type);
    if (!f) return {};
    const p = f.names.path ?? [f.match].flat()[0];
    if (!this.ws.has(p)) return {};
    return this.memo(`names:${type}`, [p, ...(f.names.alsoReads ?? [])], () => {
      if (f.names.get) return f.names.get(this.ctx);
      const doc = this.open(p), t = this.table(doc, f.names.table), out = {};
      doc.tables[t.id].forEach((r, i) => { out[recordKey(t, r, i, this.ctx)] = recordLabel(t, r, i, this.ctx); });
      return out;
    });
  }
  name(type, id) { return this.names(type)[id] ?? ''; }

  /** Every field with ref: type that has this id: [{ path, table, index, key, label, field, formatTitle }] */
  refs(type, id) {
    const out = [];
    for (const { path: p } of this.ws.list()) {
      const f = this.formatOf(p);
      if (!f || f.noRefs) continue;
      const index = this.refIndex(p, f);
      for (const r of index.get(`${type}:${id}`) ?? []) out.push({ path: p, format: f.id, formatTitle: f.title, ...r });
    }
    return out;
  }
  refIndex(p, f) {
    return this.memo(`refs:${p}`, [p], () => {
      const map = new Map();
      const hasRef = t => typeof t.fields === 'function' || t.fields?.some(x => x.ref || x.columns?.some(c => c.ref));
      if (!f.tables.some(hasRef)) return map;
      let doc;
      try { doc = this.open(p); } catch { return map; }
      const ctx = { ...this.ctx, doc };
      for (const t of f.tables) if (hasRef(t)) doc.tables[t.id].forEach((rec, index) => {
        const add = (refType, value, field) => {
          if (!value || typeof value !== 'number') return;
          const k = `${refType}:${value}`;
          if (!map.has(k)) map.set(k, []);
          map.get(k).push({ table: t.id, tableTitle: t.title, index, key: recordKey(t, rec, index, ctx), label: recordLabel(t, rec, index, ctx), field });
        };
        for (const x of fieldsOf(t, rec, ctx)) {
          const ref = typeof x.ref === 'function' ? x.ref(rec) : x.ref;
          if (ref) [readField(x, rec)].flat().forEach(v => add(ref, v, x.name));
          else if (x.columns?.some(c => c.ref)) for (const row of readField(x, rec)) for (const c of x.columns) if (c.ref) add(c.ref, row[c.name], `${x.name}.${c.name}`);
        }
      });
      return map;
    });
  }
}

/** The part of a field the browser needs. Functions don't survive JSON. */
function clientField(f) {
  const { get, set, ...rest } = f;
  if (typeof rest.ref === 'function') delete rest.ref;
  rest.computed = !!get && !set;
  return rest;
}
