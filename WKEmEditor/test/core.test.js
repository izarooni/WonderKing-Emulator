import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { hasChecksum, xorCopy, encodeText, decodeText } from '../server/binary.js';
import { blank, decode, encode, pictureInfo } from '../server/images.js';
import { real, tempApp } from './helpers.js';

const SHOP = 'value/baseshopdata.dat';

test('edit, undo, save, backup and deploy', async () => {
  const original = real(SHOP);
  const { ws, docs, dir } = await tempApp({ [SHOP]: original }, { [SHOP]: xorCopy(original) });
  const count = docs.rows(SHOP).total;
  docs.edit([{ path: SHOP, ops: [{ op: 'set', index: 0, values: { stock: [{ item: 1, bundle: 2, price: 3, level: 4 }] } }] }], 'Set');
  assert.deepEqual(docs.row(SHOP, undefined, 0).values.stock, [{ item: 1, bundle: 2, price: 3, level: 4 }]);
  const { results } = docs.edit([{ path: SHOP, ops: [{ op: 'insert', index: 1, records: [{ hex: docs.row(SHOP, undefined, 0).hex, values: { npc: 999 } }] }] }], 'Insert');
  assert.deepEqual(results[0].inserted, [1]);
  docs.edit([{ path: SHOP, ops: [{ op: 'delete', indexes: [0, 2] }] }], 'Delete');
  assert.equal(docs.rows(SHOP).total, count - 1);
  assert.equal(docs.row(SHOP, undefined, 0).key, 999);
  assert.ok(hasChecksum(ws.read(SHOP)));
  assert.ok(fs.readFileSync(path.join(dir, SHOP)).equals(original), 'nothing is written before save');
  const after = ws.read(SHOP);
  ws.undo(); ws.undo(); ws.undo();
  assert.ok(ws.read(SHOP).equals(original));
  assert.equal(ws.status().dirty.length, 0);
  ws.redo(); ws.redo(); ws.redo();
  assert.ok(ws.read(SHOP).equals(after));

  assert.deepEqual(ws.save(), [SHOP]);
  assert.ok(fs.readFileSync(path.join(dir, SHOP)).equals(after));
  assert.ok(fs.readFileSync(path.join(dir, 'work/backup/saved/original', SHOP)).equals(original));
  assert.deepEqual(ws.deployPlan(), [{ path: SHOP, state: 'changed' }]);
  ws.deploy();
  assert.ok(fs.readFileSync(path.join(dir, 'game', SHOP)).equals(xorCopy(after)), 'the game gets the encoded file');
  assert.ok(fs.readFileSync(path.join(dir, 'work/backup/game/original', SHOP)).equals(xorCopy(original)));
  assert.deepEqual(ws.deployPlan(), []);
  ws.undo();
  assert.equal(ws.status().dirty.length, 1, 'undo works after saving');
});

test('an encrypted value folder stays encrypted, and the game gets the same bytes', async () => {
  const PLAIN = 'value/MissionGiftData.dat', WARP = 'value/warp_1.dat', HEAD = 'value/npcdataH.dat', QUESTS = 'value/SubSct2.dat';
  const files = { [SHOP]: xorCopy(real(SHOP)), [WARP]: xorCopy(real(WARP)), [PLAIN]: real(PLAIN), [HEAD]: real(HEAD), [QUESTS]: real(QUESTS) };
  const { ws, docs, dir } = await tempApp(files, { ...files, 'SubSct2.dat': files[QUESTS] });
  const disk = p => fs.readFileSync(path.join(dir, p));
  assert.ok(ws.encrypted);
  for (const p of Object.keys(files)) assert.ok(ws.read(p).equals(real(p)), p);
  assert.deepEqual(ws.deployPlan(), [], 'nothing changed yet');
  docs.edit([{ path: SHOP, ops: [{ op: 'delete', indexes: [0] }] }], 'Delete');
  const after = ws.read(SHOP), small = Buffer.from('abc');
  ws.commit('x', ['value/New_1.dat', 'value/warp_9999.dat', 'value/monsterdata_99.dat'].map(path => ({ path, data: small })));
  ws.save();
  assert.ok(disk(SHOP).equals(xorCopy(after)));
  assert.ok(disk('value/New_1.dat').equals(xorCopy(small)));
  assert.ok(disk('value/warp_9999.dat').equals(xorCopy(small)));
  assert.ok(disk('value/monsterdata_99.dat').equals(small), 'the game has these files plain');
  assert.ok(ws.read(SHOP).equals(after));
  assert.equal(ws.deploy().length, 4);
  for (const f of ws.list()) if (f.path !== QUESTS) assert.ok(disk(f.path).equals(disk(f.path.replace('value/', 'game/value/'))), f.path);
  assert.deepEqual(ws.deployPlan(), []);
});

test('a folder with encrypted and decrypted files is refused', async () => {
  await assert.rejects(tempApp({ [SHOP]: xorCopy(real(SHOP)), 'value/basemapdata.dat': real('value/basemapdata.dat') }), /must be the same/);
});

test('files are added, copied, deleted, and stay inside of their folders', async () => {
  const { ws } = await tempApp({ [SHOP]: real(SHOP), 'picdata/npcpic_1.dat': Buffer.alloc(524288) });
  for (const p of ['value/../x.dat', 'value//x', '../x', 'value/a\\..\\b', 'C:/x', 'value/', 'value/a:b']) assert.throws(() => ws.read(p), undefined, p);
  ws.commit('x', [{ path: 'value/New_1.dat', data: Buffer.from('abc') }]);
  assert.ok(ws.list().some(f => f.path === 'value/New_1.dat'));
  ws.commit('x', [{ path: 'picdata/npcpic_1.dat', data: null }]);
  assert.ok(!ws.has('picdata/npcpic_1.dat'));
  ws.save();
  assert.ok(fs.existsSync(path.join(ws.cfg.clientDir, 'picdata/npcpic_1.dat')), 'only deploy touches the game');
  assert.ok(!ws.has('picdata/npcpic_1.dat'));
  assert.deepEqual(ws.deployPlan().map(x => `${x.path} ${x.state}`).sort(), ['picdata/npcpic_1.dat deleted', 'value/New_1.dat new', `${SHOP} new`].sort());
  ws.undo();
  ws.save();
  assert.ok(ws.has('picdata/npcpic_1.dat'));
});

test('invalid values are refused and change nothing', async () => {
  const { ws, docs } = await tempApp({ [SHOP]: real(SHOP) });
  const set = values => () => docs.edit([{ path: SHOP, ops: [{ op: 'set', index: 0, values }] }]);
  assert.throws(set({ npc: 2 ** 31 }), /outside/);
  assert.throws(set({ npc: 1.5 }), /whole/);
  assert.throws(set({ npc: '' }), /number/);
  assert.throws(set({ nothing: 1 }), /unknown field/);
  assert.throws(set({ stock: Array(151).fill({}) }), /limit/);
  assert.equal(ws.status().dirty.length, 0);
});

test('text survives both code pages', () => {
  const all = Buffer.from(Array.from({ length: 255 }, (_, i) => i + 1));
  assert.ok(encodeText(decodeText(all)).equals(all));
  assert.ok(encodeText('훈련용 A', 'cp949').equals(Buffer.from('c8c6b7c3bfeb2041', 'hex')));
  assert.throws(() => encodeText('훈'), /can't store/);
});

test('pictures: writing back what was read changes nothing, and edits arrive', () => {
  for (const [name, size] of [['picdata/a.dat', 32768], ['picdata/1_uisource_131.dat', 32768], ['picdata/a_8b.dat', 16384], ['picdata/omi_ui_source_01_8b.dat', 4 << 20], ['picdata/a_1b.dat', 8192]]) {
    const info = pictureInfo(name, size), noise = Buffer.alloc(size);
    for (let i = 0; i < size; i++) noise[i] = (i * 7919 + (i >> 5) * 31) & 255;
    assert.ok(encode(noise, info, decode(noise, info)).equals(noise), name);
    const px = Buffer.alloc(8 * 8 * 4);
    for (let i = 0; i < 64; i++) px.set([255, 0, 0, i < 32 ? 255 : 0], i * 4);
    const out = decode(encode(blank(info), info, px, 4, 4, 8, 8), info);
    const at = (x, y) => [...out.subarray((y * info.width + x) * 4, (y * info.width + x) * 4 + 4)];
    assert.deepEqual(at(5, 5), [255, 0, 0, 255], name);
    assert.equal(at(5, 11)[3], 0, name);
    assert.equal(at(0, 0)[3], 0, name);
  }
});
