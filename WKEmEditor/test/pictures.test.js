import test from 'node:test';
import assert from 'node:assert/strict';
import { blank, decode, encode, pictureInfo, shrink } from '../server/images.js';
import { DATA, INDEX, list, replace, toWav } from '../server/soundbank.js';
import { realApp, tempApp } from './helpers.js';

const { ws } = await realApp();
const load = p => { const b = ws.read(p); return [b, pictureInfo(p, b.length)]; };
const pixel = (d, i, x, y) => [...d.subarray((y * i.width + x) * 4, (y * i.width + x) * 4 + 4)];

test('formats of files whose name says nothing', () => {
  for (const [p, f] of [['mappic_101', 'A4R4G4B4'], ['mappic_65', 'A1R5G5B5'], ['W_tutorial_UI_02', 'A4R4G4B4'], ['0_minimappic_0', 'R5G6B5'], ['mappic_48_op', 'R5G6B5'], ['npcpic_45', 'A1R5G5B5'], ['mapnamepic_34', 'RUNS']]) {
    assert.equal(load(`picdata/${p}.dat`)[1].format, f, p);
  }
});

test('one file of each kind is unchanged by writing back its pixels', () => {
  const seen = new Set();
  for (const f of ws.list()) {
    const i = pictureInfo(f.path, f.size), k = i && `${i.format} ${i.width}x${i.height}`;
    if (!i || seen.has(k)) continue;
    seen.add(k);
    const b = ws.read(f.path);
    assert.ok(encode(b, i, decode(b, i)).equals(b), f.path);
  }
  assert.ok(seen.size > 10);
});

test('every map name picture is packed like the original', () => {
  for (const f of ws.list().filter(x => /mapnamepic/.test(x.path) && x.size > 2)) {
    const [b, i] = load(f.path), d = decode(b, i), e = Buffer.from(d);
    e.set([255, 255, 255, 255], 0);
    const changed = encode(b, i, e);
    assert.deepEqual(pixel(decode(changed, i), i, 0, 0), [255, 255, 255, 255]);
    assert.ok(encode(changed, i, d).equals(b), f.path);
  }
});

test('transparent pixels never become the magenta filling, which the game would draw', () => {
  const [b, i] = load('picdata/npcpic_45.dat'), d = decode(b, i);
  let at = 0;
  while (b.readUInt16LE(at * 2) !== 0xFC1F) at++;
  const x = at % i.width, y = Math.floor(at / i.width);
  assert.deepEqual(pixel(d, i, x, y), [255, 0, 255, 0]);
  assert.equal(encode(b, i, Buffer.alloc(4), x, y, 1, 1).readUInt16LE(at * 2), 0);
  assert.ok(blank(i).every(v => v === 0));
});

test('lists get small pictures', () => {
  const [b, i] = load('picdata/mappic_65.dat'), s = shrink(decode(b, i), i.width, i.height, 128);
  assert.deepEqual([s.width, s.height, s.rgba.length], [128, 128, 65536]);
});

const wav = (samples, { channels = 1, rate = 22050 } = {}) => {
  const b = Buffer.alloc(44 + samples.length * 2);
  b.write('RIFF', 0); b.writeUInt32LE(b.length - 8, 4); b.write('WAVEfmt ', 8); b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(channels, 22);
  b.writeUInt32LE(rate, 24); b.writeUInt32LE(rate * channels * 2, 28); b.writeUInt16LE(channels * 2, 32); b.writeUInt16LE(16, 34); b.write('data', 36); b.writeUInt32LE(samples.length * 2, 40);
  samples.forEach((s, i) => b.writeInt16LE(s, 44 + i * 2));
  return b;
};
test('sound effects: neighbours stay the same when one gets longer, shorter or silent', () => {
  const index = ws.read(INDEX), data = ws.read(DATA), all = list(index).filter(s => s.size);
  const [a, b, c] = all.slice(5, 8), before = toWav(index, data, a.id), after = toWav(index, data, c.id);
  const check = r => { assert.ok(toWav(r.index, r.data, a.id).equals(before)); assert.ok(toWav(r.index, r.data, c.id).equals(after)); assert.ok(r.data.length >= 80000000); return r; };
  const long = check(replace(index, data, b.id, wav(Array(b.size).fill(1000))));
  assert.equal(list(long.index)[b.id].size, b.size * 2);
  const short = check(replace(long.index, long.data, b.id, wav([1, 2, 3])));
  assert.equal(toWav(short.index, short.data, b.id).readInt16LE(44 + 4), 3);
  assert.equal(toWav(short.index, short.data, b.id).readInt16LE(44 + 6), 0);
  assert.ok(toWav(check(replace(index, data, b.id, null)).index, check(replace(index, data, b.id, null)).data, b.id).subarray(44).every(v => v === 0));
  assert.ok(toWav(index, data, b.id).equals(toWav(...Object.values(replace(index, data, b.id, toWav(index, data, b.id))), b.id)));
  assert.throws(() => replace(index, data, b.id, Buffer.from('nonsense')), /not a WAV/);
  const free = list(index).find(s => !s.size && s.id);
  check(replace(index, data, free.id, wav([5, 6])));
});

test('routes: crop, create and refuse', async () => {
  const app = await tempApp({ 'picdata/npcpic_45.dat': ws.read('picdata/npcpic_45.dat') });
  await new Promise(r => app.server.listen(0, '127.0.0.1', r));
  const base = `http://localhost:${app.server.address().port}/api/`, post = (u, body) => fetch(base + u, { method: 'POST', headers: { 'X-WKEM': '1' }, body });
  const px = await (await fetch(`${base}pixels?path=picdata/npcpic_45.dat&x=10&y=20&w=30&h=40`)).arrayBuffer();
  assert.equal(px.byteLength, 8 + 30 * 40 * 4);
  assert.equal((await fetch(`${base}pic?path=picdata/npcpic_45.dat&x=500&w=30`)).status, 400);
  assert.equal((await fetch(`${base}pic?path=picdata/npcpic_45.dat&format=DXT1`)).status, 400);
  assert.equal((await post('pic?path=picdata/npcpic_9999.dat&size=256', Buffer.alloc(0))).status, 200);
  assert.equal(app.ws.read('picdata/npcpic_9999.dat').length, 131072);
  assert.equal((await post('pic?path=picdata/npcpic_9998.dat&size=300', Buffer.alloc(0))).status, 400);
  assert.equal((await post('pic?path=picdata/npcpic_45.dat&x=0&y=0&w=2&h=2', Buffer.alloc(5))).status, 400);
  app.server.close();
});
