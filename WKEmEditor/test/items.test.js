import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { loadConfig } from '../server/config.js';
import { tempApp } from './helpers.js';

const dir = loadConfig().valueDir, read = p => fs.readFileSync(path.join(dir, p.slice(6)));
const ITEMS = 'value/baseitemdata.dat', SKILLS = 'value/basemagicdata.dat', CLASSES = 'value/basecharacterstatdata.dat', PETS = 'value/basepetstatdata.dat', WORDS = 'value/PetWord.dat', TEXTS = 'value/SkillAccount.dat', MALL = 'value/Client_BillingItemData.dat';
const app = async (...files) => {
  const { ws, docs } = await tempApp(Object.fromEntries(files.map(p => [p, read(p)])));
  const at = (p, key) => docs.rows(p).rows.find(r => r.key === key)?.index;
  return { ws, docs, at, row: (p, key) => docs.row(p, undefined, at(p, key)), run: (p, ...ops) => docs.edit([{ path: p, ops }]).results[0] };
};

test('values of a known item', async () => {
  const { row } = await app(ITEMS), { values: v } = row(ITEMS, 129);
  for (const [k, x] of Object.entries({ name: 'Pearl Necklace', kind: 2, type: 15, level: 60, price: 1000, maxStack: 1, enchantable: 1, slot: 9, description: '[Craft Item]' })) assert.equal(v[k], x, k);
});

test('item ids are unique and stay in the range of the client', async () => {
  const { docs, ws, at, row, run } = await app(ITEMS), before = Buffer.from(ws.read(ITEMS)), index = at(ITEMS, 129);
  assert.throws(() => run(ITEMS, { op: 'set', index, values: { id: 1 } }), /used twice/);
  assert.throws(() => run(ITEMS, { op: 'set', index, values: { id: 6500 } }), /outside 1 to 6499/);
  assert.throws(() => run(ITEMS, { op: 'insert', records: [{ hex: row(ITEMS, 129).hex }] }), /used twice/);
  assert.ok(ws.read(ITEMS).equals(before), 'a refused change leaves the file alone');
  const taken = new Set(docs.rows(ITEMS).rows.map(r => r.key)), [i] = run(ITEMS, { op: 'insert', records: [{}] }).inserted, id = docs.row(ITEMS, undefined, i).key;
  assert.ok(id >= 1 && id <= 6499 && !taken.has(id), 'a new item gets a free id');
  ws.undo();
  assert.ok(ws.read(ITEMS).equals(before));
});

test('values that are stored in several places', async () => {
  const { ws, at, row, run } = await app(ITEMS), before = Buffer.from(ws.read(ITEMS)), index = at(ITEMS, 129);
  for (const field of ['job1', 'pet', 'teacher']) {
    const old = row(ITEMS, 129).values[field];
    run(ITEMS, { op: 'set', index, values: { [field]: 3 } });
    assert.equal(row(ITEMS, 129).values[field], 3, field);
    run(ITEMS, { op: 'set', index, values: { [field]: old } });
    assert.equal(row(ITEMS, 129).values[field], old, field);
    while (ws.status().dirty.length) ws.undo();
    assert.ok(ws.read(ITEMS).equals(before), field);
  }
});

test('skill values for each level', async () => {
  const { ws, at, row, run } = await app(SKILLS), before = Buffer.from(ws.read(SKILLS)), { values: v, fields } = row(SKILLS, 19), index = at(SKILLS, 19);
  assert.equal(v.name, 'Holy Divine');
  assert.equal(v.maxLevel, 15);
  const level = fields.filter(f => f.group === 'Levels');
  assert.ok(level.length > 50 && level.every(f => f.array === 50 && f.part));
  const mp = level.find(f => f.label === 'MP').name;
  assert.deepEqual(v[mp].slice(0, 15), [18, 19, 20, 22, 23, 26, 27, 28, 29, 30, 31, 34, 35, 36, 37]);
  const next = v[mp].slice();
  next[14] = 99;
  run(SKILLS, { op: 'set', index, values: { [mp]: next } });
  assert.deepEqual(row(SKILLS, 19).values[mp], next);
  const after = ws.read(SKILLS), changed = [...after.keys()].filter(i => after[i] !== before[i]);
  assert.ok(changed.filter(i => i >= 4).length === 1, 'one byte besides the checksum');
  assert.throws(() => run(SKILLS, { op: 'set', index, values: { maxLevel: 51 } }));
  assert.throws(() => run(SKILLS, { op: 'set', index, values: { id: 800 } }), /outside 1 to 799/);
});

test('pets, their phrases and classes', async () => {
  const { docs, at, row, run } = await app(PETS, WORDS, CLASSES);
  assert.equal(row(PETS, 10).values.name, 'Black Draco');
  assert.deepEqual(row(PETS, 10).values.forms, [11, 12, 0, 0]);
  assert.throws(() => run(PETS, { op: 'set', index: at(PETS, 10), values: { id: 35 } }), /outside 1 to 34/);
  const [i] = run(PETS, { op: 'insert', records: [{}] }).inserted;
  assert.equal(docs.row(PETS, undefined, i).key, 34);
  assert.throws(() => run(PETS, { op: 'insert', records: [{}] }));

  const index = at(WORDS, 10), { lines } = row(WORDS, 10).values;
  assert.deepEqual(lines[1], { chance: 30, phrase1: 'Are we racing?', phrase2: 'Come with me~' });
  lines[1] = { chance: 30, phrase1: '', phrase2: 'Only one' };
  lines[4] = { chance: 20, phrase1: '', phrase2: '' };
  run(WORDS, { op: 'set', index, values: { lines } });
  const { values: v } = row(WORDS, 10);
  assert.deepEqual(v.lines[1], { chance: 30, phrase1: 'Only one', phrase2: '' }, 'the first phrase is never empty');
  assert.equal(v.lines[4].chance, 0, 'no chance without a phrase, the client would divide by zero');
  assert.deepEqual([v.counts[1], v.counts[4], v.counts[8]], [1, 0, 2]);

  assert.equal(docs.rows(CLASSES).rows.find(r => r.key === 2).label, 'Mage');
  assert.deepEqual(row(CLASSES, 2).values.stats, [6, 6, 14, 16, 3, 11]);
});

test('captions belong to the skill of their place', async () => {
  const { docs, run } = await app(TEXTS);
  assert.equal(docs.rows(TEXTS).total, 1000);
  assert.throws(() => run(TEXTS, { op: 'delete', indexes: [0] }));
  assert.throws(() => run(TEXTS, { op: 'insert', records: [{}] }));
});

test('products of the cash shop', async () => {
  const { docs, at, row, run } = await app(MALL, ITEMS), { values: v } = row(MALL, 2826), index = at(MALL, 2826);
  assert.deepEqual([v.item, v.category, v.isChest, v.options.length, v.options[0].price, v.rewards.length], [4354, 4, 1, 1, 199, 10]);
  assert.equal(docs.rows(MALL).rows[index].label, 'Panda Mount Chest');
  assert.equal(v.rewards.reduce((n, r) => n + r.weight, 0), 100);
  const other = docs.rows(MALL).rows.find(r => r.key !== 2826).key;
  assert.throws(() => run(MALL, { op: 'set', index, values: { item: row(MALL, other).values.item } }), /used twice/);
  assert.throws(() => run(MALL, { op: 'set', index, values: { id: other } }), /used twice/);
  const contents = [{ ...v.contents[0], item: 129 }];
  run(MALL, { op: 'set', index, values: { contents } });
  assert.equal(row(MALL, 2826).values.contents.length, 1);
  assert.equal(Buffer.from(row(MALL, 2826).hex, 'hex')[15], 1, 'the number of contents is stored too');
});
