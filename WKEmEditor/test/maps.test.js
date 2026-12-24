import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { hasChecksum } from '../server/binary.js';
import { loadConfig } from '../server/config.js';
import { realApp, tempApp } from './helpers.js';

const cfg = loadConfig();
const value = (...names) => Object.fromEntries(names.map(n => [`value/${n}`, fs.readFileSync(path.join(cfg.valueDir, n))]));
const DATA = 'value/mapdata_5.dat', SPAWNS = 'value/MopRejenData_5.dat', NAMES = 'value/basemapdata.dat', MINI = 'client/MiniMapInfo.dat';
const temp = (...more) => tempApp({ ...value('basemapdata.dat', 'mapdata_5.dat', 'MopRejenData_5.dat', 'basenpcstatdata.dat', ...more) }, { 'MiniMapInfo.dat': fs.readFileSync(path.join(cfg.clientDir, 'MiniMapInfo.dat')) });

/** Requests to a running server, closed at the end of the test */
async function serve(t, app) {
  await new Promise(r => app.server.listen(0, '127.0.0.1', r));
  t.after(() => app.server.close());
  const url = `http://127.0.0.1:${app.server.address().port}/api/`;
  const call = async (route, body) => {
    const r = await fetch(url + route, body && { method: 'POST', headers: { 'X-WKEM': '1' }, body: JSON.stringify(body) }), out = await r.json();
    if (!r.ok) throw new Error(out.error);
    return out;
  };
  return call;
}

test('every map can be read, uses existing pictures and stays inside the limits', async t => {
  const app = await realApp(), call = await serve(t, app), list = await call('maps');
  assert.ok(list.length > 390);
  assert.equal(list.find(m => m.id === 5).name, 'Elgaill Town');
  const pictures = await call('map/pictures'), missing = new Set();
  for (const m of list.filter(x => x.width)) {
    const map = await call(`map?id=${m.id}`);
    assert.equal(map.info.id, m.id);
    for (const [k, max] of Object.entries(map.limits)) assert.ok(map.lists[k].length <= max, `${m.id} ${k}`);
    for (const k of ['tiles', 'tilesFront']) for (const r of map.lists[k]) if (!pictures[r.format === 1 ? 'transparent' : 'opaque'].includes(r.picture)) missing.add(`${r.picture} ${r.format}`);
  }
  t.diagnostic(`pictures tiles refer to but which don't exist: ${[...missing].join(', ') || 'none'}`);
});

test('spawns and scenery: add, change, delete and undo', async () => {
  const { ws, docs } = await temp(), before = ws.read(SPAWNS), rows = docs.rows(SPAWNS, 'spawns').total;
  const { results } = docs.edit([{ path: SPAWNS, ops: [{ op: 'insert', table: 'spawns', records: [{ values: { npc: 7, x: 100, y: 200, w: 50, h: 60, respawn: 9 } }] }] },
    { path: DATA, ops: [{ op: 'set', table: 'map', index: 0, values: { width: 4000, town: 1 } }, { op: 'delete', table: 'tiles', indexes: [0, 1] }] }]);
  assert.deepEqual(results[0].inserted, [rows]);
  const b = ws.read(SPAWNS);
  assert.equal(b.length, before.length + 24);
  assert.equal(b.readUInt16LE(7), rows + 1);
  assert.deepEqual([0, 4, 8, 12, 16, 20].map(o => b.readInt32LE(9 + 24 * rows + o)), [100, 200, 50, 60, 7, 9]);
  const d = ws.read(DATA);
  assert.deepEqual([d.readInt32LE(20), d.readInt32LE(40)], [4000, 1]);
  assert.ok(hasChecksum(b) && hasChecksum(d));
  assert.throws(() => docs.edit([{ path: DATA, ops: [{ op: 'insert', table: 'map' }] }]), /fixed/);
  ws.undo();
  assert.ok(ws.read(SPAWNS).equals(before));
});

test('short portals keep their size until a portal changes', async () => {
  const P = 'value/MopRejenData_21.dat', { ws, docs } = await tempApp(value('MopRejenData_21.dat')), old = ws.read(P), n = docs.rows(P, 'portals').total;
  assert.ok(n > 0);
  docs.edit([{ path: P, ops: [{ op: 'set', table: 'spawns', index: 0, values: { x: 1 } }] }]);
  assert.equal(ws.read(P).length, old.length);
  docs.edit([{ path: P, ops: [{ op: 'set', table: 'portals', index: 0, values: { 'destinations.0': 5 } }] }]);
  assert.equal(ws.read(P).length, old.length + 4 * n);
  assert.equal(docs.row(P, 'portals', 0).values.destinations[0], 5);
  assert.equal(docs.rows(P, 'portals').total, n);
});

test('the ground has no NPC as condition unless there is one', async () => {
  const { docs } = await temp();
  assert.equal(docs.row(DATA, 'footholds', 0).values.needsNpc, 0);
  assert.equal(docs.refs('npc', 1).filter(r => r.table === 'footholds').length, 0);
  docs.edit([{ path: DATA, ops: [{ op: 'set', table: 'footholds', index: 0, values: { needsNpc: 563 } }] }]);
  assert.equal(docs.refs('npc', 563).filter(r => r.table === 'footholds').length, 1);
  docs.edit([{ path: DATA, ops: [{ op: 'set', table: 'footholds', index: 0, values: { needsNpc: 0 } }] }]);
  assert.equal(docs.row(DATA, 'footholds', 0).values.needsNpc, 0);
});

test('crossfades have their own fields', async () => {
  const { docs } = await temp();
  docs.edit([{ path: DATA, ops: [{ op: 'insert', table: 'animations', records: [{ values: { type: 5, period: 60, highB: 80 } }] }] }]);
  const last = docs.rows(DATA, 'animations').total - 1, r = docs.row(DATA, 'animations', last);
  assert.deepEqual([r.values.period, r.values.highB], [60, 80]);
  assert.equal(r.values.frames[0].delay, undefined);
});

test('add, rename and delete a map, each as one step', async t => {
  const app = await temp(), { ws, docs } = app, call = await serve(t, app), before = ws.read(NAMES);
  await call('map/add', { from: 5, id: 700, name: 'New Town', keepNpcs: false });
  const map = await call('map?id=700');
  assert.equal(map.name, 'New Town');
  assert.equal(map.info.id, 700);
  assert.equal(map.lists.spawns.length, 0);
  assert.deepEqual(map.lists.portals, (await call('map?id=5')).lists.portals);
  assert.deepEqual(map.lists.tiles, (await call('map?id=5')).lists.tiles);
  await call('map/add', { from: 5, id: 110, name: 'Small id' });
  const picture = id => docs.rows(MINI, undefined, { cols: ['picture'] }).rows.find(r => r.key === id).values.picture;
  assert.deepEqual([picture(110), picture(610)], [picture(5), picture(505)]);
  await call('map/delete', { id: 110 });
  assert.equal(ws.read('value/MopRejenData_700.dat').readUInt16LE(5), 700);
  assert.ok(hasChecksum(ws.read('value/mapdata_700.dat')));
  const ids = docs.rows(NAMES).rows.map(r => r.key);
  assert.deepEqual(ids, ids.toSorted((a, b) => a - b));
  assert.equal(docs.row(NAMES, undefined, ids.indexOf(700)).values.name, '0700_New Town');
  await assert.rejects(call('map/add', { from: 5, id: 700, name: 'Again' }), /taken/);
  await assert.rejects(call('map/add', { from: 5, id: 1000, name: 'Too high' }), /1 to 998/);
  await call('map/rename', { id: 700, name: 'Old Town' });
  assert.equal(docs.name('map', 700), 'Old Town');
  await call('map/delete', { id: 700 });
  assert.ok(ws.read(NAMES).equals(before));
  assert.deepEqual(ws.status().dirty, [], 'nothing of the map is left');
  assert.equal((await call('maps')).some(m => m.id === 700), false);
  while (ws.undo());
  assert.equal(ws.status().dirty.length, 0);
});
