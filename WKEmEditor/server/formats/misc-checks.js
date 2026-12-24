// npcdataH.dat and wearitemdataH.dat hold the checksum of npcdataSum.dat and wearitemdataSum.dat: int32 at 4, the signed
// sum of all bytes. If it is wrong, the client shows an error and DELETES the Sum file [00411650, 004144A0].
import { UserError } from '../binary.js';

// The client copies exactly this many bytes, a file with another size makes it crash
export const SUM_FILES = [
  { sum: 'value/npcdataSum.dat', head: 'value/npcdataH.dat', size: 17768000 },
  { sum: 'value/wearitemdataSum.dat', head: 'value/wearitemdataH.dat', size: 41912000 },
];

export function byteSum(buf) {
  let sum = 0;
  for (let i = 0; i < buf.length; i++) { const x = buf[i]; sum += x > 127 ? x - 256 : x; }
  return sum | 0;
}

/**
 * Adds the matching H file to a set of changes ([{ path, data }], see Workspace.commit) which contains a Sum file, so that
 * both are one undo step. Workspace.commit calls it for every change, so the H file always fits. Refuses a size the client can't read.
 */
export function withSumHeads(ws, changes) {
  let out = [...changes];
  const find = p => changes.find(c => c.path.toLowerCase() === p.toLowerCase());
  for (const f of SUM_FILES) {
    const sum = find(f.sum), head = find(f.head);
    if (!sum && !head) continue;
    const data = sum ? sum.data : ws.has(f.sum) ? ws.read(f.sum) : null;
    if (!data) continue;
    if (data.length !== f.size) throw new UserError(`${f.sum} must keep its size of ${f.size} bytes, the game can't read any other`);
    const next = Buffer.from(head?.data ?? (ws.has(f.head) ? ws.read(f.head) : Buffer.alloc(10, 0xCC)));
    if (next.length !== 10) throw new UserError(`${f.head} must have 10 bytes`);
    next.writeInt32LE(byteSum(data), 4);
    out = [...out.filter(c => c !== head), { path: f.head, data: next }];
  }
  return out;
}

export default {
  id: 'sumheads', title: 'Checksum of a Sum file', category: 'Technical', match: SUM_FILES.map(f => f.head), noRefs: true,
  help: 'The game deletes the matching Sum file when this checksum is wrong.',
  tables: [{
    id: 'records', title: 'Checksum', single: true, size: 10,
    fields: [
      { name: 'sum', label: 'Checksum', off: 4, type: 'i32', help: 'Signed sum of all bytes of npcdataSum.dat or wearitemdataSum.dat' },
      { name: 'unk0', off: 0, type: 'hex', len: 4, hidden: true }, { name: 'unk8', off: 8, type: 'hex', len: 2, hidden: true },
    ],
  }],
  parse(buf, path) {
    if (buf.length !== 10) throw new UserError(`${path} has ${buf.length} bytes, expected 10`);
    return { tables: { records: [buf] } };
  },
  build: doc => Buffer.from(doc.tables.records[0]),
};
