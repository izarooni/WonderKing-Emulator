// Which objects a picture belongs to. { file name without .dat: [{ type, id, x?, y?, w?, h? }] }
import { FULL, NPC_SIZE, WEAR_SIZE, wearLayout } from './formats/sprites.js';

const NPC_ANI = 'value/npcdataSum.dat', NPC_STAT = 'value/basenpcstatdata.dat', ITEMS = 'value/baseitemdata.dat', WEAR = 'value/wearitemdataSum.dat';
const CELLS = 400;

function records(buf, header, size, fn) { for (let i = 0; header + (i + 1) * size <= buf.length; i++) fn(buf.subarray(header + i * size, header + (i + 1) * size), i); }

export function pictureUsers(docs) {
  const { ws } = docs, out = new Map(), seen = new Set();
  const add = (picture, user) => {
    const k = `${picture}/${user.type}/${user.id}`;
    if (seen.has(k)) return;
    seen.add(k);
    if (!out.has(picture)) out.set(picture, []);
    out.get(picture).push(user);
  };
  const files = pattern => ws.list().map(f => pattern.exec(f.path)).filter(Boolean).map(m => [m.input, +m[1]]);
  const part = (key, paths, collect) => {
    paths = paths.filter(p => ws.has(p));
    if (paths.length) for (const [p, u] of docs.memo(`picusers:${key}`, paths, () => { const list = []; collect((p, u) => list.push([p, u])); return list; })) add(p, u);
  };

  if (ws.has(NPC_ANI)) part('npc', [NPC_ANI], put => records(ws.read(NPC_ANI), 0, NPC_SIZE, (r, id) => {
    if (!id || !r.readInt32LE(0)) return;
    for (const n of pictureNumbers(r, FULL.pic, 4, (r.length - FULL.pic) / 4)) put(`npcpic_${n}`, { type: 'npc', id });
  }));
  for (const [p, id] of files(/^value\/petdata_(\d+)\.dat$/i)) part(p, [p], put => {
    for (const n of pictureNumbers(ws.read(p).subarray(4), FULL.pic, 4, 40)) put(`petpic_${n}`, { type: 'pet', id });
  });
  if (ws.has(NPC_STAT)) part('talk', [NPC_STAT], put => records(ws.read(NPC_STAT), 9, 792, r => {
    const n = r.readInt32LE(756);
    if (n > 0) put(`npctalk_${String(n).padStart(3, '0')}`, { type: 'npc', id: r.readInt32LE(4) });
  }));
  if (ws.has(ITEMS)) part('icons', [ITEMS], put => records(ws.read(ITEMS), 9, 932, r => {
    const [x, y, w, h, sheet] = [388, 392, 396, 400, 404].map(o => r.readInt32LE(o));
    if (sheet > 0) put(`itempic_${sheet}`, { type: 'item', id: r.readInt32LE(0), ...(w > 0 && h > 0 && { x, y, w, h }) });
  }));
  if (ws.has(WEAR)) part('wear', [WEAR], put => { const pic = wearLayout(2).pic; records(ws.read(WEAR), 0, WEAR_SIZE, r => {
    const id = r.readUInt16LE(2);
    if (id && r.readInt16LE(0)) for (const n of pictureNumbers(r, pic, 2, CELLS)) put(`wearitempic_${n}`, { type: 'item', id });
  }); });
  for (const id of Object.keys(docs.names('map')).map(Number)) add(`mapnamepic_${id >> 2}`, { type: 'map', id, x: 0, y: (id & 3) * 128, w: 512, h: 128 });
  for (const [p, id] of files(/^value\/mapdata_(\d+)\.dat$/i)) part(p, [p], put => { for (const n of mapPictures(ws.read(p))) put(`mappic_${n}`, { type: 'map', id }); });
  return out;
}

function pictureNumbers(rec, off, size, count) {
  const set = new Set();
  for (let i = 0; i < count && off + (i + 1) * size <= rec.length; i++) { const n = size === 2 ? rec.readInt16LE(off + i * size) : rec.readInt32LE(off + i * size); if (n > 0 && n < 100000) set.add(n); }
  return set;
}

/** Numbers of the mappic files in a mapdata file, layout as in the server's MapFactory */
function mapPictures(b) {
  const set = new Set(), i32 = o => o + 4 <= b.length ? b.readInt32LE(o) : 0;
  let p = 68;
  const [bg, tiles, anims, footholds, tiles2, anims2] = [44, 48, 52, 56, 60, 64].map(i32);
  const block = (n, size, fn) => { for (let i = 0; i < n && p + size <= b.length; i++, p += size) fn?.(p); };
  const tile = o => set.add(i32(o + 28)), anim = o => { for (let k = 0; k < Math.min(40, i32(o + 20)); k++) set.add(i32(o + 28 + 480 + k * 4)); };
  block(bg, 292, o => { for (let k = 0; k < Math.min(10, i32(o + 8)); k++) set.add(i32(o + 252 + k * 4)); });
  block(tiles, 32, tile); block(anims, 668, anim); block(footholds, 80); block(tiles2, 32, tile); block(anims2, 668, anim);
  set.delete(0);
  return set;
}
