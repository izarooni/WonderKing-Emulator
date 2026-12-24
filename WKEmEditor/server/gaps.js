// Helpers for tables whose records are only partly understood.
import { TYPES, UserError } from './binary.js';
import { fieldsOf, readField } from './schema.js';

const sizeOf = f => f.type === 'str' || f.type === 'hex' ? f.len : TYPES[f.type].size;

/** The fields, plus hidden ones named unk<offset> for all bytes no field describes. Bytes read by get/set need a list in `covers: [[off, len]]` */
export function fillGaps(size, fields) {
  const used = new Uint8Array(size);
  const mark = (off, len) => used.fill(1, off, off + len);
  const each = (c, n) => { const s = c.stride ?? sizeOf(c); for (let i = 0; i < n; i++) mark(c.off + i * s, sizeOf(c)); };
  for (const f of fields) {
    if (f.covers) f.covers.forEach(([o, n]) => mark(o, n));
    else if (f.type === 'list') { f.columns.forEach(c => each(c, f.max)); if (f.count) mark(f.count.off, TYPES[f.count.type].size); }
    else each(f, f.array ?? 1);
  }
  const unknown = [];
  for (let o = 0; o < size;) {
    if (used[o]) { o++; continue; }
    const free = n => o % n === 0 && o + n <= size && !used.subarray(o, o + n).includes(1);
    const type = free(4) ? 'i32' : free(2) ? 'u16' : 'u8';
    unknown.push({ name: `unk${o}`, label: `Unknown ${o}`, off: o, type, group: 'Unknown', hidden: true });
    o += TYPES[type].size;
  }
  return [...fields, ...unknown];
}

/**
 * Makes a format refuse ids the client can't load: outside min to max, or used twice. The client indexes arrays with them.
 * Files that already have such an id can still be edited, only new problems are refused. field: another field than the key
 */
export function guardIds(format, { min = 1, max, table = 'records', field, why }) {
  const t = format.tables.find(x => x.id === table), build = format.build, key = field ?? t.key, name = field ? field[0].toUpperCase() + field.slice(1) : 'Id';
  const problems = (rows, ctx) => {
    const seen = new Set(), bad = new Map();
    const f = fieldsOf(t, rows[0] ?? Buffer.alloc(t.size), ctx).find(x => x.name === key);
    for (const r of rows) {
      const id = readField(f, r);
      if (id < min || id > max) bad.set(`o${id}`, `${name} ${id} is outside ${min} to ${max}. ${why}`);
      else if (seen.has(id)) bad.set(`d${id}`, `${name} ${id} is used twice in ${t.title}. ${why}`);
      seen.add(id);
    }
    return bad;
  };
  format.build = (doc, path, ctx) => {
    const now = problems(doc.tables[table], ctx);
    if (now.size) {
      const before = ctx?.ws?.has(path) ? problems(format.parse(ctx.ws.read(path), path, ctx).tables[table], ctx) : new Map();
      for (const [k, text] of now) if (!before.has(k)) throw new UserError(text);
    }
    return build.call(format, doc, path, ctx);
  };
  t.create ??= records => {
    const f = t.fields.find(x => x.name === key), used = new Set(records.map(r => readField(f, r)));
    let id = min;
    while (used.has(id)) id++;
    if (id > max) throw new UserError(`${t.title}: all ids from ${min} to ${max} are used`);
    const rec = Buffer.alloc(t.size);
    TYPES[f.type].set(rec, f.off, id);
    t.blank?.(rec, id);
    return rec;
  };
  t.idRange = [min, max];
  return format;
}
