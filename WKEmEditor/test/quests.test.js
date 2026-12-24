// Quests are repeated in three files. Changes have to reach all of them, and the server must still be able to read the result.
import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import zlib from 'node:zlib';
import { realApp } from './helpers.js';

const DEFS = 'value/SubSct2.dat', TALKS = 'value/SubSct1.dat', GIFTS = 'value/MissionGiftData.dat';
const app = await realApp(), { ws, docs } = app;
await new Promise(r => app.server.listen(0, '127.0.0.1', r));
after(() => app.server.close());
const base = `http://localhost:${app.server.address().port}/api/`;
async function call(route, body) {
  const r = await fetch(base + route, body && { method: 'POST', headers: { 'X-WKEM': '1' }, body: JSON.stringify(body) }), out = await r.json();
  if (!r.ok) throw Object.assign(new Error(out.error), { status: r.status });
  return out;
}

const u16 = (b, o) => b.readUInt16LE(o), text = (b, o, n) => b.toString('latin1', o, o + n).split('\0')[0];
/** The same steps as QuestFactory.java */
function readLikeServer() {
  const quests = new Map(), d = zlib.inflateSync(ws.read(DEFS));
  for (let i = 0; i < u16(d, 0); i++) {
    const o = 2 + i * 690;
    assert.ok(!quests.has(u16(d, o)), `quest ${u16(d, o)} is there twice`);
    quests.set(u16(d, o), { title: text(d, o + 2, 41), npc: u16(d, o + 674), offers: 0, completeAt: [], during: [], prerequisites: [0, 1, 2, 3, 4].map(n => u16(d, o + 676 + n * 2)).filter(Boolean) });
  }
  assert.equal(d.length, 2 + quests.size * 690);
  const t = ws.read(TALKS);
  let end = 12290;
  for (let i = 0; i < u16(t, 0); i++) {
    const map = u16(t, 2 + i * 12), size = t.readInt32LE(6 + i * 12), off = t.readInt32LE(10 + i * 12), b = zlib.inflateSync(t.subarray(off, off + size));
    assert.equal(off, end);
    assert.deepEqual([...t.subarray(off, off + 2)], [0x78, 0xDA], 'zlib header of the original');
    end += size;
    let npc = 0, offers = 0, open = [];
    for (let o = 0, n; o < b.length; o += n) {
      const type = b[o], sub = b[o + 1];
      n = type === 1 || type === 2 ? 48 : type === 3 ? 300 : type >= 4 && type <= 12 ? 16 : type >= 0xA1 ? 96 : assert.fail(`block ${type}`);
      if (type === 1) assert.equal(u16(b, o + 5), map);
      if ([1, 2, 3, 4, 5, 7].includes(type)) open.push(type);
      if ([6, 8, 9, 10, 11, 12].includes(type)) assert.equal(open.pop(), { 6: 5, 8: 7, 9: 4, 10: 3, 11: 2, 12: 1 }[type]);
      if (type === 2) { npc = u16(b, o + 5); offers = 0; }
      if (type === 11) assert.equal(sub, offers, 'number of quests of the NPC');
      if (type !== 3) continue;
      if (sub === 0xC0) { quests.get(u16(b, o + 5))?.completeAt.push([map, npc]); quests.get(u16(b, o + 13))?.during.push([map, npc]); continue; }
      const q = quests.get(u16(b, o + 5));
      offers++;
      if (!q) assert.fail(`offer of the unknown quest ${u16(b, o + 5)}`);
      Object.assign(q, { offers: q.offers + 1, map, zed: b.readInt32LE(o + 205), exp: b.readInt32LE(o + 209), rewards: [u16(b, o + 169), u16(b, o + 185)], flags: [b[o + 163], b[o + 165]] });
      assert.equal(q.npc, npc, `quest ${u16(b, o + 5)} starts at another NPC`);
      assert.equal(text(b, o + 7, 41), q.title);
    }
    assert.deepEqual(open, []);
  }
  assert.equal(end, t.length);
  const g = ws.read(GIFTS), count = g.readInt32LE(0);
  assert.equal(g.length, 4 + count * 108);
  for (let i = 0; i < count; i++) { const o = 4 + i * 92, q = quests.get(u16(g, o)); if (q) q.gift = { zed: g.readInt32LE(o + 4), hitLimit: u16(g, o + 78), rewards: [u16(g, o + 14), u16(g, o + 30)] }; }
  for (const [id, q] of quests) assert.equal(q.offers, 1, `quest ${id} has ${q.offers} offers`);
  return quests;
}
const undoAll = async () => { while (ws.status().undo) await call('undo', {}); };

test('the original files read like the server does it', async () => {
  const q = readLikeServer();
  assert.equal(q.size, 697);
  assert.equal(docs.name('quest', 44), '1st Adv. II: Swordsman');
  assert.deepEqual((await call('quests')).filter(x => x.problems).map(x => x.id).sort((a, b) => a - b), [37, 40, 69, 258, 313, 548]);
});

test('quests of an NPC', async () => {
  const q = await call('quest?id=11'), start = await call(`npc-quests?npc=${q.values.npc}`), end = await call(`npc-quests?npc=${q.values.finishNpc}`);
  assert.deepEqual([q.values.map, q.values.npc, q.values.finishNpc], [37, 62, 61]);
  assert.ok(start.starts.some(x => x.id === 11 && x.map === 37 && x.title === docs.name('quest', 11)));
  assert.ok(end.completes.some(x => x.id === 11));
});

test('one change reaches all files and is one undo step', async () => {
  const before = [DEFS, TALKS, GIFTS].map(p => ws.read(p));
  await call('quest', { id: 11, values: { title: 'Renamed', zed: 1234, hitLimit: 7, rewards: [{ id: 71, count: 3 }], minLevel: 5 } });
  const q = readLikeServer().get(11);
  assert.equal(q.title, 'Renamed');
  assert.deepEqual([q.zed, q.gift.zed, q.gift.hitLimit, q.rewards, q.gift.rewards, q.flags], [1234, 1234, 7, [71, 3], [71, 3], [1, 1]]);
  assert.deepEqual((await call('quest?id=11')).differences, []);
  await call('quest', { id: 11, values: { zed: 0, rewards: [] } });
  assert.deepEqual(readLikeServer().get(11).flags, [0, 0]);
  await call('undo', {});
  await call('undo', {});
  [DEFS, TALKS, GIFTS].forEach((p, i) => assert.ok(ws.read(p).equals(before[i]), p));
});

test('differences are shown and repaired', async () => {
  const q = await call('quest?id=258');
  assert.deepEqual(q.differences.map(d => d.field), ['rewards']);
  await call('quest', { id: 258, values: {}, all: true });
  assert.deepEqual((await call('quest?id=258')).differences, []);
  await call('quest', { id: 548, values: {}, all: true });
  assert.deepEqual((await call('quest?id=548')).problems, []);
  readLikeServer();
  await undoAll();
});

test('add, copy, move and delete quests', async () => {
  const { ids: [a] } = await call('quest-add', { quests: [{ title: 'New one', map: 37, npc: 62, finishMap: 37, finishNpc: 61 }] });
  let all = readLikeServer();
  assert.deepEqual([all.get(a).title, all.get(a).map, all.get(a).npc, all.get(a).completeAt, all.get(a).during], ['New one', 37, 62, [[37, 61]], [[37, 62]]]);
  // on a map which has no dialogues yet
  const { ids: [b, c] } = await call('quest-add', { quests: [{ from: 11, map: 1, npc: 5 }, { from: a }] });
  all = readLikeServer();
  assert.equal(all.size, 700);
  assert.deepEqual([all.get(b).map, all.get(b).npc, all.get(b).zed], [1, 5, all.get(11).zed]);
  assert.equal(all.get(c).completeAt.length, 1);
  await call('quest', { id: b, values: { map: 39, npc: 44, finishMap: 39, finishNpc: 45, prerequisites: [a, 0, 0, 0, 0] } });
  await call('quest', { id: a, values: { id: 5000 } });
  all = readLikeServer();
  assert.deepEqual([all.get(b).map, all.get(b).npc, all.get(b).completeAt, all.get(b).prerequisites], [39, 44, [[39, 45]], [5000]]);
  assert.equal(all.get(5000).completeAt.length, 1);
  await assert.rejects(call('quest', { id: b, values: { id: 11 } }), /already used/);
  await call('quest-delete', { ids: [5000, c] });
  all = readLikeServer();
  assert.deepEqual(all.get(b).prerequisites, []);
  await call('quest-delete', { ids: [b] });
  assert.equal(readLikeServer().size, 697);
  assert.ok(ws.read(GIFTS).equals(ws.readDisk(GIFTS)));
  assert.ok(zlib.inflateSync(ws.read(DEFS)).equals(zlib.inflateSync(ws.readDisk(DEFS))));
  const { chunks } = docs.formatOf(TALKS).parse(ws.readDisk(TALKS), TALKS, docs.ctx), now = docs.open(TALKS).chunks;
  assert.deepEqual([...now.keys()], [...chunks.keys()]);
  for (const [map, c] of chunks) assert.ok(now.get(map).inflated.equals(c.inflated), `map ${map}`);
  assert.ok([...chunks].filter(([map, c]) => now.get(map).packed.equals(c.packed)).length >= 40, 'maps which were not touched keep their compressed bytes');
  await undoAll();
});

test('the end of a quest moves with its talk, also if the offer names another NPC', async () => {
  await call('quest', { id: 329, values: { finishMap: 37, finishNpc: 61 } });
  assert.deepEqual(readLikeServer().get(329).completeAt, [[37, 61]]);
  assert.equal((await call('quest?id=329')).values.finishNpc, 61);
  await undoAll();
});

test('talks', async () => {
  const d = await call('dialogue?map=37&npc=61'), t = d.talks.find(x => !x.offer), set = pages => call('edit', { path: TALKS, ops: [{ op: 'set', table: 'talks', index: t.index, values: { pages } }] });
  const pages = [
    { number: 1, lines: [{ text: 'First' }, { text: 'x'.repeat(90) }], answers: [{ action: 1, page: 2, text: 'More' }, { action: 4, page: 0, text: '2' }] },
    { number: 2, lines: [{ text: 'Second' }], answers: [{ action: 4, page: 0, text: '대화' }] },
  ];
  await set(pages);
  assert.deepEqual((await call('dialogue?map=37&npc=61')).talks.find(x => x.index === t.index).values.pages, pages);
  readLikeServer();
  await assert.rejects(set([{ ...pages[0], lines: [{ text: 'x'.repeat(91) }] }]), /limit is 90/);
  await assert.rejects(set([pages[0]]), /there is no page 2/);
  await assert.rejects(set([pages[1], pages[1]]), /two pages/);
  await undoAll();
  // a second offer of the same quest would hide the first one from the server
  const offer = docs.open(TALKS).tables.talks.find(r => r[5] === 0xC1).toString('hex');
  await assert.rejects(call('edit', { path: TALKS, ops: [{ op: 'insert', table: 'talks', records: [{ hex: offer }] }] }), /already has an offer/);
});

test('damaged files are refused', () => {
  for (const [p, b] of [[DEFS, Buffer.from('nonsense')], [DEFS, zlib.deflateSync(Buffer.alloc(9, 1))], [TALKS, Buffer.alloc(50)], [GIFTS, Buffer.alloc(3)]]) assert.throws(() => docs.formatOf(p).parse(b, p, docs.ctx), { name: 'Error' });
});
