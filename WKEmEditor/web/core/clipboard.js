// Cut, copy and paste of records. The system clipboard gets JSON, so records can be pasted into another tab too.
import { edit, editMany, get } from './api.js';

let last = null; // also here because reading the system clipboard may be refused
const MARK = 'wkem-records';

/** Tables of the same kind can exchange records */
const kindOf = (format, table) => `${format}/${table}`;

/** records: [{ hex, label }] */
export async function copyRecords({ path, format, table, records, cut = false, indexes }) {
  last = { type: MARK, kind: kindOf(format, table), path, table, records, cut: cut ? { path, table, indexes } : null };
  const { cut: _, ...shared } = last;
  await navigator.clipboard.writeText(JSON.stringify(shared, null, 1)).catch(() => {});
}
export const cutState = () => last?.cut ?? null;
export const clearCut = () => { if (last) last.cut = null; };

export async function readClipboard() {
  let data = null;
  try { data = JSON.parse(await navigator.clipboard.readText()); } catch { /* not ours, or not allowed */ }
  if (data?.type !== MARK) return last;
  return last && JSON.stringify(data.records) === JSON.stringify(last.records) ? last : data;
}
/** Pastes at index (end without one). A cut is a move: both happen in one undo step. Returns new indexes. */
export async function pasteRecords({ path, format, table, index, prepare }) {
  const c = await readClipboard();
  if (!c) throw new Error('Nothing has been copied yet');
  if (c.kind !== kindOf(format, table)) throw new Error(`The copied records are from "${c.kind}" and don't fit here`);
  const n = c.records.length, what = n === 1 ? 'record' : `${n} records`;
  let records = c.records.map(r => ({ hex: r.hex }));
  if (c.cut) {
    const from = c.cut;
    last.cut = null;
    if (from.path === path && from.table === table) {
      const before = from.indexes.filter(i => index !== undefined && i < index).length;
      const at = index === undefined ? undefined : index - before;
      return edit(path, [{ op: 'delete', table, indexes: from.indexes }, { op: 'insert', table, index: at, records }], `Move ${what}`);
    }
    const r = await editMany([{ path: from.path, ops: [{ op: 'delete', table: from.table, indexes: from.indexes }] }, { path, ops: [{ op: 'insert', table, index, records }] }], `Move ${what}`);
    return r.results[1].inserted;
  }
  if (prepare) records = await prepare(records); // for example gives the copies a free id
  if (!records) return []; // prepare has done everything itself
  return edit(path, { op: 'insert', table, index, records }, `Paste ${what}`);
}
export async function hexOf(path, table, indexes) {
  return Promise.all(indexes.map(async index => { const r = await get('row', { path, table, index }); return { hex: r.hex, label: r.label }; }));
}
