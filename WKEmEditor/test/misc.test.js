import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { loadConfig } from '../server/config.js';
import { SUM_FILES, byteSum, withSumHeads } from '../server/formats/misc-checks.js';
import { tempApp } from './helpers.js';

const real = p => fs.readFileSync(path.join(loadConfig().valueDir, p.slice(6)));
const app = (...paths) => tempApp(Object.fromEntries(paths.map(p => [p, real(p)])));

test('the checksums of the Sum files match, and follow a change', async () => {
  const { ws } = await app(...SUM_FILES.flatMap(f => [f.sum, f.head]));
  for (const f of SUM_FILES) {
    assert.equal(ws.read(f.sum).length, f.size);
    assert.equal(ws.read(f.head).readInt32LE(4), byteSum(ws.read(f.sum)), f.sum);
    const data = Buffer.from(ws.read(f.sum));
    data[5000] ^= 0x81;
    const all = withSumHeads(ws, [{ path: f.sum, data }]);
    assert.equal(all.length, 2);
    assert.equal(all[1].data.readInt32LE(4), byteSum(data));
    assert.throws(() => withSumHeads(ws, [{ path: f.sum, data: data.subarray(1) }]), /size/);
  }
});

test('monster book', async () => {
  const p = 'value/MonsterBook/CollectionClientData.ccb', { docs } = await app(p);
  const { rows } = docs.rows(p, undefined, { cols: '*' });
  assert.equal(rows.length, 13);
  assert.equal(rows[1].label, 'Yellow Puma');
  for (const { values: v } of rows) assert.equal(v.card4Npc, v.npc);
  assert.match(rows[1].values.line1, /^It's actually the weake/);
  docs.edit([{ path: p, ops: [{ op: 'set', index: 1, values: { line2: 'Hello', card1Item: 7 } }, { op: 'insert', records: [{ hex: docs.row(p, undefined, 0).hex }] }] }]);
  assert.equal(docs.rows(p).total, 14);
  assert.equal(docs.row(p, undefined, 1).values.line2, 'Hello');
});

test('world map', async () => {
  const index = 'value/WorldMap/WorldMapIndex.dat', buttons = 'value/WorldMap/WorldMapBtn.dat', { ws, docs } = await app(index, buttons);
  assert.deepEqual(docs.row(index, undefined, 8).values.maps[4], { map: 57, number: 5 });
  assert.deepEqual(docs.row(buttons, undefined, 57).values, { map: 57, x: 391, y: 311 });
  docs.edit([{ path: buttons, ops: [{ op: 'set', index: 57, values: { x: 1, y: 2 } }] }]);
  assert.equal(ws.read(buttons).readUInt16LE(1000 + 57 * 2), 1);
  assert.equal(ws.read(buttons).readUInt16LE(2000 + 57 * 2), 2);
  const maps = docs.row(index, undefined, 8).values.maps;
  docs.edit([{ path: index, ops: [{ op: 'set', index: 8, values: { maps: maps.slice(1) } }] }]);
  assert.equal(ws.read(index).readUInt16LE(8 * 200), maps[1].map);
  assert.equal(ws.read(index).readUInt16LE(4000 + 8 * 200), maps[1].number);
  assert.throws(() => docs.edit([{ path: index, ops: [{ op: 'set', index: 8, values: { maps: [{ map: 1001, number: 1 }] } }] }]), /1000/);
});

test('animations: frames can be added and removed', async () => {
  const p = 'value/AniData.dat', { docs } = await app(p);
  const top = docs.row(p, undefined, 4).values.top;
  assert.equal(top.length, 5);
  docs.edit([{ path: p, ops: [{ op: 'set', index: 4, values: { top: [...top, top[0]] } }] }]);
  assert.deepEqual(docs.row(p, undefined, 4).values.top, [...top, top[0]]);
});

test('every way to change a Sum file corrects its H file, and both are deployed together', async () => {
  const { tempApp } = await import('./helpers.js');
  const fs = await import('node:fs'), path = await import('node:path');
  const { loadConfig } = await import('../server/config.js');
  const { SUM_FILES, byteSum } = await import('../server/formats/misc-checks.js');
  const { sum, head } = SUM_FILES[0], real = p => fs.readFileSync(path.join(loadConfig().valueDir, p.slice(6)));
  const { ws, docs } = await tempApp({ [sum]: real(sum), [head]: real(head) });
  const fits = () => assert.equal(ws.read(head).readInt32LE(4), byteSum(ws.read(sum)));
  fits();
  docs.edit([{ path: sum, ops: [{ op: 'bytes', offset: 17768, hex: '05' }] }]);
  fits();
  ws.revert([head]);
  fits();
  ws.undo();
  fits();
  assert.equal(ws.status().dirty.length, 0);
  ws.redo();
  ws.save();
  ws.deploy([sum]);
  const game = p => fs.readFileSync(path.join(ws.cfg.clientDir, p));
  assert.equal(game(head).readInt32LE(4), byteSum(game(sum)), 'the game gets both, not encoded');
});
