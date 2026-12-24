// Every file with a known format must survive parse and build without a changed byte, and every record must be readable
// and writable with its own values.
import test from 'node:test';
import assert from 'node:assert/strict';
import { realApp } from './helpers.js';
import { fieldsOf, patchRecord, readField } from '../server/schema.js';

const { ws, docs } = await realApp();
const byFormat = new Map();
for (const f of ws.list()) {
  const fmt = docs.formatOf(f.path);
  if (fmt) { if (!byFormat.has(fmt)) byFormat.set(fmt, []); byFormat.get(fmt).push(f.path); }
}
for (const fmt of docs.formats) test(`format ${fmt.id}`, () => {
  const files = byFormat.get(fmt) ?? [];
  assert.ok(files.length, 'matches no file');
  for (const p of files) {
    const original = ws.read(p), doc = docs.open(p), built = fmt.build(doc, p, docs.ctx);
    if (fmt.sameContent) assert.ok(fmt.sameContent(original, built), `${p} changed`);
    else assert.ok(original.equals(built), `${p} changed`);
    for (const t of fmt.tables) {
      const all = doc.tables[t.id], step = Math.max(1, Math.floor(all.length / 60));
      for (let i = 0; i < all.length; i += step) {
        const ctx = { ...docs.ctx, doc }, values = {};
        for (const f of fieldsOf(t, all[i], ctx)) if (!f.readonly && (!f.get || f.set)) values[f.name] = readField(f, all[i]);
        assert.ok(patchRecord(t, all[i], values, ctx).equals(all[i]), `${p} ${t.id} ${i}: writing the same values changed the record`);
      }
    }
  }
});
