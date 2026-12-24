import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { hasChecksum } from '../server/binary.js';
import { loadConfig } from '../server/config.js';
import { groupOf, titleOf } from '../server/api/layouts.js';
import { hasPicture } from '../server/formats/layouts.js';
import { realApp, tempApp } from './helpers.js';

const dir = loadConfig().valueDir, read = p => fs.readFileSync(path.join(dir, p.slice(6)));
const RESTART = 'value/1_PopupGameRestart.dat', STORE = 'value/1_PopupItemStore.dat', LOGIN = 'value/1_LoginPart.dat', WORLD = 'value/0_PopupWorldMap_39.dat';
const app = () => tempApp(Object.fromEntries([RESTART, STORE, LOGIN, WORLD].map(p => [p, read(p)])));

test('exactly the window layouts are matched', async () => {
  const { ws, docs } = await realApp();
  const found = new Set(ws.list().filter(f => docs.formatOf(f.path)?.id === 'layouts').map(f => f.path));
  assert.equal(found.size, 391);
  for (const p of found) docs.open(p);
  for (const p of ['value/WorldMap/WorldMapBtn.dat', 'value/WorldMap/WorldMapIndex.dat', 'value/monsterdata_1.dat']) assert.ok(!found.has(p), p);
  // nothing else in value/ has this structure
  const { default: format } = await import('../server/formats/layouts.js');
  for (const f of ws.list()) {
    if (!f.path.startsWith('value/') || !f.path.endsWith('.dat') || found.has(f.path) || f.size > 20000) continue;
    const b = ws.read(f.path);
    assert.throws(() => { format.parse(b, f.path); if (!hasChecksum(b)) throw new Error('checksum'); }, undefined, `${f.path} looks like a window`);
  }
});

test('values of the restart window', async () => {
  const { docs } = await app();
  assert.deepEqual(docs.row(RESTART, 'window', 0).values, { srcX: 0, srcY: 530, x: 0, y: 0, w: 236, h: 178 });
  const { values } = docs.row(RESTART, 'buttons', 1);
  assert.deepEqual(values, { srcX: 0, srcY: 408, stacked: 0, x: 30, y: 129, w: 85, h: 19, hitX: 30, hitY: 129, hitW: 85, hitH: 19 });
  const w = docs.row(RESTART, 'window', 0).values;
  assert.equal(hasPicture(values, w), true);
  assert.equal(hasPicture(docs.row(RESTART, 'buttons', 0).values, w), false); // covers the window, only takes the mouse
});

test('elements can be added, changed and deleted', async () => {
  const { docs, ws } = await app(), before = Buffer.from(ws.read(RESTART));
  docs.edit([{ path: RESTART, ops: [{ op: 'insert', table: 'labels', records: [{ values: { align: 1, color: [1, 2, 3], x: 5, y: 6, w: 70, h: 15 } }] }] }]);
  const b = ws.read(RESTART);
  assert.equal(b.length, before.length + 30);
  assert.ok(hasChecksum(b));
  assert.equal(b.readInt16LE(22), before.readInt16LE(22) + 1);
  assert.deepEqual([...Array(15).keys()].map(i => b.readInt16LE(b.length - 30 + i * 2)).filter((_, i) => i < 5 || i > 10), [1, 0, 1, 2, 3, 5, 6, 70, 15]);
  docs.edit([{ path: RESTART, ops: [{ op: 'delete', table: 'labels', indexes: [docs.open(RESTART).tables.labels.length - 1] }] }]);
  assert.ok(ws.read(RESTART).equals(before));
  assert.throws(() => docs.edit([{ path: RESTART, ops: [{ op: 'insert', table: 'checks', records: Array(16).fill({}) }] }]), /limit is 15/);
});

test('tabs of a group can be added and removed', async () => {
  const { docs, ws } = await app(), before = Buffer.from(ws.read(STORE)), { tabs } = docs.row(STORE, 'groups', 0).values;
  assert.ok(tabs.length > 1);
  docs.edit([{ path: STORE, ops: [{ op: 'set', table: 'groups', index: 0, values: { tabs: [...tabs, { ...tabs[0], x: 99 }] } }] }]);
  assert.equal(ws.read(STORE).length, before.length + 22);
  assert.equal(docs.row(STORE, 'groups', 0).values.tabs.at(-1).x, 99);
  docs.edit([{ path: STORE, ops: [{ op: 'set', table: 'groups', index: 0, values: { tabs } }] }]);
  assert.ok(ws.read(STORE).equals(before));
});

test('the first number of texts depends on what they are for', async () => {
  const { docs } = await app();
  assert.equal(docs.row(LOGIN, 'inputs', 0).values.maxLength, 20);
  assert.equal(docs.row(WORLD, 'labels', 0).values.map, 37);
  assert.equal(docs.row(WORLD, 'labels', 0).values.align, undefined);
});

test('every window the game uses knows sheets which exist', async () => {
  const { ws, docs } = await realApp();
  const sheets = JSON.parse(fs.readFileSync(new URL('../server/data/ui-sheets.json', import.meta.url), 'utf8'));
  const all = Object.entries(sheets).filter(([p]) => ws.has(p) && docs.formatOf(p)?.id === 'layouts');
  assert.equal(all.length, 391);
  for (const [p, e] of all) for (const s of [e.window, e.buttons, e.groups, e.checks, ...Object.values(e.byButton ?? {})]) if (s) assert.ok(ws.has(s), `${p}: ${s}`);
  assert.ok(all.filter(([, e]) => e.used).length > 225);
});

test('readable titles', () => {
  assert.deepEqual(['1_PopupItemStore_1', '1_PopupGameRestart', '1_PopupPvPStart', '1_XMasCoinExchange', '0_LoginPart_0_x', 'PopConfirmation', '1_PopupCookDevelop_0'].map(n => titleOf(`value/${n}.dat`)),
    ['Item store 1', 'Game restart', 'PvP start', 'Christmas coin exchange', 'Login part 0 large', 'Confirmation', 'Cook develop']);
  assert.equal(groupOf('value/1_PopupGuild.dat'), 'Guild');
});
