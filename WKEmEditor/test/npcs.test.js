import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { hasChecksum } from '../server/binary.js';
import { loadConfig } from '../server/config.js';
import { tempApp } from './helpers.js';

const NPCS = 'value/basenpcstatdata.dat', SOUNDS = 'value/npcsoundcountdata.dat', RECTS = 'value/npcrectdata.dat';
const real = Object.fromEntries([NPCS, SOUNDS, RECTS].map(p => [p, fs.readFileSync(path.join(loadConfig().valueDir, p.slice(6)))]));
const app = () => tempApp(real);
const at = (docs, p, id) => docs.rows(p).rows.find(r => r.key === id).index;

test('stats are read like the server reads them', async () => {
  const { docs } = await app();
  const v = docs.row(NPCS, undefined, at(docs, NPCS, 150)).values;
  assert.equal(v.name, 'Serpenit');
  assert.deepEqual([v.level, v.type, v.hp, v.exp, v.speed, v.attackMin, v.attackMax, v.defense, v.accuracy, v.evasion], [75, 1, 320000, 14000, 2, 460, 470, 80, 800, 100]);
  assert.deepEqual([v.moneyMin, v.moneyMax, v.moneyChance, v.skill1, v.skill2, v.skill4], [1480, 1540, 100, 414, 403, 415]);
  assert.deepEqual(v.elementDefense, [156, 156, 156, 125]);
  assert.deepEqual([v.elementAttackMin, v.elementAttackMax], [[265, 0, 0, 0], [265, 0, 0, 0]]);
  assert.equal(docs.name('npc', 9), 'Adell Schmit');
});

test('drops keep the defaults of unused rows and the rest of the record', async () => {
  const { docs, ws } = await app();
  const index = at(docs, NPCS, 63), before = ws.read(NPCS);
  const drops = [{ item: 70, chance: 50, quantity: 2 }, { item: 71, chance: 5, quantity: 1 }];
  docs.edit([{ path: NPCS, ops: [{ op: 'set', index, values: { drops } }] }]);
  const after = ws.read(NPCS), o = 9 + index * 792;
  assert.deepEqual(docs.row(NPCS, undefined, index).values.drops, drops);
  assert.equal(after.readInt32LE(o + 204), 2);
  assert.ok(hasChecksum(after));
  assert.ok(before.subarray(o + 448, before.length).equals(after.subarray(o + 448)));
});

test('sounds and hit areas move between counts and lists', async () => {
  const { docs, ws } = await app();
  const i = at(docs, SOUNDS, 20), all = docs.rows(SOUNDS).total;
  assert.deepEqual(docs.row(SOUNDS, undefined, i).values.sounds.map(s => s.sound), [111, 123]);
  docs.edit([{ path: SOUNDS, ops: [{ op: 'set', index: i, values: { sounds: [{ sound: 5 }] } }, { op: 'insert', records: [{ values: { npc: 999, sounds: [{ sound: 1 }, { sound: 2 }] } }] }] }]);
  assert.equal(ws.read(SOUNDS).length, real[SOUNDS].length - 4 + 5 + 8);
  assert.deepEqual(docs.row(SOUNDS, undefined, all).values.sounds, [{ sound: 1 }, { sound: 2 }]);
  assert.ok(hasChecksum(ws.read(SOUNDS)));

  const r = at(docs, RECTS, 422), rects = docs.row(RECTS, undefined, r).values.rects;
  assert.deepEqual(rects, [{ action: 31, frame: 0, left: 386, top: 3, right: 612, bottom: 501 }]);
  docs.edit([{ path: RECTS, ops: [{ op: 'set', index: r, values: { rects: [...rects, { action: 2, frame: 3, left: 1, top: 2, right: 3, bottom: 4 }] } }] }]);
  assert.deepEqual(docs.row(RECTS, undefined, r).values.rects.map(x => x.action), [2, 31], 'the file is sorted by action and frame');
  assert.equal(ws.read(RECTS).length, real[RECTS].length + 16);
  assert.throws(() => docs.edit([{ path: RECTS, ops: [{ op: 'set', index: r, values: { rects: [{ action: 40 }] } }] }]), /0 to 39/);
});

test('an NPC is found by the files which use it', async () => {
  const { docs } = await tempApp({ ...real, 'value/baseshopdata.dat': fs.readFileSync(path.join(loadConfig().valueDir, 'baseshopdata.dat')) });
  const refs = docs.refs('npc', 9);
  assert.ok(refs.some(r => r.format === 'shops' && r.key === 9 && r.label === 'Adell Schmit'));
});
