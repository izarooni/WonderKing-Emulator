// The table engine. A format turns a file into named tables of raw records (Buffers) and back. Fields describe parts of
// a record; bytes no field describes are kept as they are. See FORMATS.md.
import { TYPES, UserError, readNumber, writeNumber, readString, writeString, seal } from './binary.js';

export const fieldsOf = (table, rec, ctx) => typeof table.fields === 'function' ? table.fields(rec, ctx) : table.fields || [];

const colStride = c => c.stride ?? (c.type === 'str' || c.type === 'hex' ? c.len : TYPES[c.type].size);

function readScalar(f, rec, off) {
  if (f.type === 'str') return readString(rec, off, f.len, f.enc);
  if (f.type === 'hex') return rec.toString('hex', off, off + f.len);
  return readNumber(f.type, rec, off);
}
function writeScalar(f, rec, off, value, name) {
  if (f.type === 'str') return writeString(rec, off, f.len, value, f.enc, name);
  if (f.type === 'hex') {
    const s = String(value).replace(/\s+/g, '');
    if (!/^[0-9a-f]*$/i.test(s) || s.length !== f.len * 2) throw new UserError(`${name}: needs exactly ${f.len} bytes of hex`);
    Buffer.from(s, 'hex').copy(rec, off);
    return;
  }
  writeNumber(f.type, rec, off, value, name);
}

/** list = parallel arrays or an array of structs, shown as rows. countField (off+type) or, without it, up to the last used row */
function readList(f, rec) {
  let n = f.max;
  if (f.count) n = Math.max(0, Math.min(f.max, readNumber(f.count.type, rec, f.count.off)));
  else {
    const used = i => f.columns.some(c => { const v = readScalar(c, rec, c.off + i * colStride(c)); return v !== 0 && v !== ''; });
    while (n > 0 && !used(n - 1)) n--;
  }
  const rows = [];
  for (let i = 0; i < n; i++) {
    const row = {};
    for (const c of f.columns) row[c.name] = readScalar(c, rec, c.off + i * colStride(c));
    rows.push(row);
  }
  return rows;
}
function writeList(f, rec, rows, name) {
  if (!Array.isArray(rows)) throw new UserError(`${name}: expected a list`);
  if (rows.length > f.max) throw new UserError(`${name}: ${rows.length} rows, the limit is ${f.max}`);
  const old = readList(f, rec).length;
  for (const c of f.columns) {
    const stride = colStride(c);
    rows.forEach((row, i) => {
      const v = row[c.name] ?? c.default ?? (c.type === 'str' ? '' : c.type === 'hex' ? '00'.repeat(c.len) : 0);
      writeScalar(c, rec, c.off + i * stride, v, `${name} ${i + 1} ${c.label || c.name}`);
    });
    for (let i = rows.length; i < old; i++) rec.fill(0, c.off + i * stride, c.off + i * stride + (c.len ?? TYPES[c.type].size));
  }
  if (f.count) writeNumber(f.count.type, rec, f.count.off, rows.length, `${name} count`);
}

export function readField(f, rec) {
  if (f.get) return f.get(rec);
  if (f.type === 'list') return readList(f, rec);
  if (f.array) return Array.from({ length: f.array }, (_, i) => readScalar(f, rec, f.off + i * colStride(f)));
  if (f.bit !== undefined) return (readNumber(f.type, rec, f.off) >>> f.bit) & 1;
  return readScalar(f, rec, f.off);
}
export function writeField(f, rec, value) {
  const name = f.label || f.name;
  if (f.readonly) throw new UserError(`${name} can't be edited`);
  if (f.set) return f.set(rec, value);
  if (f.type === 'list') return writeList(f, rec, value, name);
  if (f.array) {
    if (!Array.isArray(value) || value.length !== f.array) throw new UserError(`${name}: needs ${f.array} values`);
    return value.forEach((v, i) => writeScalar(f, rec, f.off + i * colStride(f), v, `${name} ${i + 1}`));
  }
  if (f.bit !== undefined) {
    const old = readNumber(f.type, rec, f.off), mask = 2 ** f.bit;
    const on = Math.floor(old / mask) % 2 !== 0 && old >= 0 || (old >>> f.bit & 1) === 1;
    if (on !== !!Number(value)) writeNumber(f.type, rec, f.off, on ? old - mask : old + mask, name);
    return;
  }
  writeScalar(f, rec, f.off, value, name);
}

export function readRecord(table, rec, ctx) {
  const out = {};
  for (const f of fieldsOf(table, rec, ctx)) out[f.name] = readField(f, rec);
  return out;
}

/** Returns a changed copy. "stats.3" sets one element of an array. */
export function patchRecord(table, rec, values, ctx) {
  let next = Buffer.from(rec);
  for (const [key, value] of Object.entries(values)) {
    const [name, index] = key.split('.');
    // looked up every time because the layout may depend on a field that was just set
    const f = fieldsOf(table, next, ctx).find(x => x.name === name);
    if (!f) throw new UserError(`unknown field ${name}`);
    if (index !== undefined) {
      if (!f.array || !(index >= 0 && index < f.array)) throw new UserError(`unknown field ${key}`);
      const all = readField(f, next);
      all[+index] = value;
      writeField(f, next, all);
    } else writeField(f, next, value);
    if (table.normalize) next = table.normalize(next, name) || next;
  }
  return next;
}

export function recordKey(table, rec, index, ctx) {
  if (typeof table.key === 'function') return table.key(rec, index, ctx);
  if (!table.key) return index;
  const f = fieldsOf(table, rec, ctx).find(x => x.name === table.key);
  return f ? readField(f, rec) : index;
}
export function recordLabel(table, rec, index, ctx) {
  if (typeof table.label === 'function') return table.label(rec, index, ctx);
  if (!table.label) return '';
  const f = fieldsOf(table, rec, ctx).find(x => x.name === table.label);
  return f ? String(readField(f, rec)) : '';
}

export function newRecord(table, records, ctx) {
  let rec;
  if (table.create) rec = table.create(records, ctx);
  else if (table.size) rec = Buffer.alloc(table.size);
  else throw new UserError(`${table.title}: copy an existing record instead, a blank one can't be made`);
  return rec;
}

export function splitRecords(buf, off, count, size) {
  const out = new Array(count);
  for (let i = 0; i < count; i++) out[i] = buf.subarray(off + i * size, off + (i + 1) * size);
  return out;
}

/**
 * The usual file: int32 checksum, uint8 version, int32 count, then records of one size.
 * opts: id, title, category, match, size, fields, version, header (9), countOff (5), countType, checksum (true), key, label,
 * columns, max, names ... everything that isn't for the file goes to the table.
 */
export function recordFile(opts) {
  const { id, title, category, match, size, version, header = 9, countOff = 5, countType = 'i32', checksum = true, names, help, ...table } = opts;
  return {
    id, title, category, match, names, help,
    tables: [{ id: 'records', title, size, ...table }],
    parse(buf, path) {
      if (buf.length < header) throw new UserError(`${path} is too short for ${title}`);
      if (version !== undefined && buf[4] !== version) throw new UserError(`${path} has version ${buf[4]}, expected ${version}`);
      const count = readNumber(countType, buf, countOff);
      if (count < 0 || buf.length < header + count * size) throw new UserError(`${path} has ${buf.length} bytes, too few for ${count} records`);
      return { tables: { records: splitRecords(buf, header, count, size) }, head: buf.subarray(0, header), tail: buf.subarray(header + count * size) };
    },
    build(doc) {
      const head = Buffer.from(doc.head);
      writeNumber(countType, head, countOff, doc.tables.records.length, 'count');
      const out = Buffer.concat([head, ...doc.tables.records, doc.tail]);
      return checksum ? seal(out) : out;
    },
  };
}
