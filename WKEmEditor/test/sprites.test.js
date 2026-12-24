import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { loadConfig } from '../server/config.js';
import { hasChecksum } from '../server/binary.js';
import { byteSum } from '../server/formats/misc-checks.js';
import { wearSlots } from '../server/api/sprites.js';
import { tempApp } from './helpers.js';

const real = p => fs.readFileSync(path.join(loadConfig().valueDir, p));
const load = (...names) => tempApp(Object.fromEntries(names.map(n => [`value/${n}`, real(n)])));
const NPC = 'value/npcdataSum.dat', WEAR = 'value/wearitemdataSum.dat', ITEMS = 'value/baseitemdata.dat', WEAR_SIZE = 6448;
/** What the client checks while it loads: the checksum and the item id in every record [004144A0] */
function checkWear(ws) {
  const wear = ws.read(WEAR), slots = wearSlots(ws.read(ITEMS));
  assert.equal(wear.length, 6500 * WEAR_SIZE);
  assert.equal(ws.read('value/wearitemdataH.dat').readInt32LE(4), byteSum(wear), 'checksum');
  for (let i = 0; i < 6500; i++) assert.equal(wear.readInt16LE(i * WEAR_SIZE) === 3 ? wear.readUInt16LE(i * WEAR_SIZE + 2) : null, slots[i]?.item ?? null, `record ${i}`);
}

test('editing an NPC animation updates the checksum in the same step', async () => {
  const { ws, docs } = await load('npcdataSum.dat', 'npcdataH.dat');
  const frames = docs.row(NPC, 'records', 57).values.action4;
  docs.edit([{ path: NPC, ops: [{ op: 'set', index: 57, values: { action4: [...frames, frames[0]] } }] }], 'Add frame');
  assert.equal(docs.row(NPC, 'records', 57).values.action4.length, frames.length + 1);
  assert.equal(ws.read('value/npcdataH.dat').readInt32LE(4), byteSum(ws.read(NPC)));
  ws.undo();
  assert.equal(ws.status().dirty.length, 0);
});

test('an action with more than 10 frames uses the cells behind it', async () => {
  const { docs } = await load('npcdataSum.dat', 'npcdataH.dat');
  const { values } = docs.row(NPC, 'records', 9);
  assert.equal(values.action31.length, 16);
  assert.ok(values.action31.every(f => f.w > 0 && f.pic > 0));
  // 18 is followed by 19, so there is no room for more than 10
  const frame = docs.row(NPC, 'records', 57).values.action18[0];
  assert.throws(() => docs.edit([{ path: NPC, ops: [{ op: 'set', index: 57, values: { action18: Array(11).fill(frame) } }] }]), /limit is 10/);
});

test('the equipment table follows the items', async () => {
  const { ws, docs } = await load('baseitemdata.dat', 'wearitemdataSum.dat', 'wearitemdataH.dat', 'eyeframedataA_1467.dat');
  checkWear(ws);
  const items = docs.rows(ITEMS).rows, source = items.find(r => r.key === 300) ?? items[299];
  const animated = items.find(r => r.key === 1467);
  const slotOf = id => wearSlots(ws.read(ITEMS)).findIndex(s => s?.item === id);
  const record = id => ws.read(WEAR).subarray(slotOf(id) * WEAR_SIZE, (slotOf(id) + 1) * WEAR_SIZE);
  const equipment = items.find(r => slotOf(r.key) > 1), before = Buffer.from(record(equipment.key));

  // a copy of an item gets the look of the original, in the middle of the file too
  const hex = i => docs.row(ITEMS, undefined, i).hex;
  docs.edit([{ path: ITEMS, ops: [{ op: 'insert', index: 0, records: [{ hex: hex(equipment.index), values: { id: 6200 } }, { hex: hex(animated.index), values: { id: 6201 } }] }] }], 'Copy items');
  checkWear(ws);
  assert.ok(record(6200).subarray(4).equals(before.subarray(4)));
  assert.ok(ws.has('value/eyeframedataA_6201.dat'));
  const own = ws.read('value/eyeframedataA_6201.dat');
  assert.ok(hasChecksum(own) && own.readInt32LE(8) === 6201);

  // deleting closes the gap, undo restores everything
  docs.edit([{ path: ITEMS, ops: [{ op: 'delete', indexes: [equipment.index + 2, source.index + 2] }] }], 'Delete items');
  checkWear(ws);
  ws.undo(); ws.undo();
  assert.equal(ws.status().dirty.length, 0);
  assert.ok(record(equipment.key).equals(before));
});

test('worn equipment has frames for the same actions as the character', async () => {
  const { docs } = await load('baseitemdata.dat', 'wearitemdataSum.dat', 'characterdata_1.dat');
  const body = docs.row('value/characterdata_1.dat', 'record', 0).values;
  let fits = 0, all = 0;
  for (let i = 1; i < 5134; i += 25) {
    const { values } = docs.row(WEAR, 'records', i);
    for (let a = 0; a < 40; a++) values[`action${a}`].forEach((f, n) => { if (f.w) { all++; if (n < body[`action${a}`].length) fits++; } });
  }
  assert.ok(all > 1000 && fits / all > 0.98, `${fits} of ${all}`);
});
