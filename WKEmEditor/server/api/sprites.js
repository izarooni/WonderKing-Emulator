// Animations for the browser, and the files which have to change together with others.
import { UserError, seal } from '../binary.js';
import { withSumHeads } from '../formats/misc-checks.js';
import { FULL, NPC_SIZE, WEAR_SIZE, actionName, room, wearLayout } from '../formats/sprites.js';

const NPC = 'value/npcdataSum.dat', WEAR = 'value/wearitemdataSum.dat', ITEMS = 'value/baseitemdata.dat';
const ITEM_SIZE = 932, LAYERS = [376, 380, 384], WEAR_SLOTS = 6500;
const TICK = 1000 / 60; // [004E3C00] divides by 60 to show seconds

function itemRecords(buf) {
  const n = buf.readInt32LE(5), out = [];
  for (let i = 0; i < n; i++) { const r = buf.subarray(9 + i * ITEM_SIZE, 9 + (i + 1) * ITEM_SIZE); if (r.length === ITEM_SIZE) out.push(r); }
  return out;
}
/** [{ item, layer }] by record of wearitemdataSum: the client numbers them while it reads the items [004148C0]. 0 is empty, 1 the ears */
export function wearSlots(itemBuf) {
  const out = [null, { item: 1, layer: -1 }];
  for (const r of itemRecords(itemBuf)) LAYERS.forEach((o, layer) => { if (r.readInt32LE(o)) out.push({ item: r.readInt32LE(0), layer }); });
  return out;
}
const slotKey = s => `${s.item}/${s.layer}`;

/** wearitemdataSum has to have the records in the order of the items, otherwise the client deletes it. New items get those of their original */
function syncWear(ws, before, after) {
  const oldSlots = wearSlots(before), slots = wearSlots(after);
  if (oldSlots.length === slots.length && slots.every((s, i) => !s || slotKey(s) === slotKey(oldSlots[i]))) return [];
  if (slots.length > WEAR_SLOTS) throw new UserError(`There are ${slots.length} pieces of equipment, the game's limit is ${WEAR_SLOTS}`);
  const wear = ws.read(WEAR), at = new Map(oldSlots.flatMap((s, i) => s ? [[slotKey(s), i]] : []));
  const rec = i => wear.subarray(i * WEAR_SIZE, (i + 1) * WEAR_SIZE);
  const oldItems = new Map(itemRecords(before).map(r => [r.readInt32LE(0), r]));
  const same = r => Buffer.concat([r.subarray(4, 408), r.subarray(684)]).toString('latin1'); // without id, name and description
  let originals;
  const originalOf = r => {
    if (!originals) { originals = new Map(); for (const [id, o] of oldItems) if (!originals.has(same(o))) originals.set(same(o), id); }
    return originals.get(same(r));
  };
  const newItems = new Map(itemRecords(after).map(r => [r.readInt32LE(0), r])), out = Buffer.alloc(wear.length), copies = new Map();
  slots.forEach((s, i) => {
    if (!s) return rec(0).copy(out, 0);
    const to = i * WEAR_SIZE;
    let from = at.get(slotKey(s));
    if (from === undefined) {
      const source = originalOf(newItems.get(s.item));
      if (source !== undefined) { from = at.get(`${source}/${s.layer}`); copies.set(s.item, source); }
    }
    if (from !== undefined) rec(from).copy(out, to);
    else { out.writeInt16LE(3, to); out.writeInt16LE(30, to + 4); out.writeInt16LE(newItems.get(s.item).readInt32LE(36), to + 6); }
    out.writeUInt16LE(s.item, to + 2);
  });
  const changes = [{ path: WEAR, data: out }];
  // equipment with its own animation and vehicles also have a file with the id of the item
  for (const [item, source] of copies) for (const f of ['eyeframedata', 'eyeframedataA', 'eyeframedataB', 'eyeframedataC', 'T', 'shop']) {
    const from = `value/${f}_${source}.dat`, to = `value/${f}_${item}.dat`;
    if (!ws.has(from) || ws.has(to)) continue;
    const b = Buffer.from(ws.read(from));
    b.writeInt32LE(item, 8);
    changes.push({ path: to, data: seal(b) });
  }
  return changes;
}

export default function (app) {
  const { ws, docs } = app;

  // Every change of a file passes commit(), so the dependent files become part of the same undo step here
  const commit = ws.commit.bind(ws);
  ws.commit = (label, changes) => {
    const all = [...changes], find = p => all.find(c => c.path.toLowerCase() === p.toLowerCase());
    const items = find(ITEMS);
    if (items?.data && ws.has(ITEMS) && ws.has(WEAR) && !find(WEAR)) all.push(...syncWear(ws, ws.read(ITEMS), items.data).filter(c => !find(c.path)));
    return commit(label, withSumHeads(ws, all));
  };

  const one = p => ws.has(p) ? p : null;
  function locate(type, id) {
    if (type === 'npc') return { path: NPC, index: id };
    if (type === 'pet') return { path: one(`value/petdata_${id}.dat`), index: 0 };
    if (type === 'character') return { path: one(`value/characterdata_${id}.dat`), index: 0 };
    if (type === 'wear') {
      const slot = docs.memo('wearSlotsByItem', [ITEMS], () => { const m = new Map(); wearSlots(ws.read(ITEMS)).forEach((s, i) => { if (s && !m.has(s.item)) m.set(s.item, []); if (s) m.get(s.item).push(i); }); return m; }).get(id);
      return slot ? { path: WEAR, index: slot[0], layers: slot } : { path: null };
    }
    throw new UserError(`unknown type ${type}`);
  }
  const PIC = { npc: 'npcpic', pet: 'petpic', character: 'characterpic', wear: 'wearitempic' };
  const picPath = (type, n) => { const p = `picdata/${PIC[type]}_${n}.dat`; return n && ws.has(p) ? p : null; };

  /** Frames with ox, oy of the top left corner relative to the object. index is the action's number, cell the place in the record */
  function sprite(type, id, layer) {
    const at = locate(type, id);
    if (!at.path) return null;
    const table = docs.open(at.path).format.tables[0].id, index = layer ? at.layers?.[layer] : at.index, rec = docs.open(at.path).tables[table][index];
    if (!rec) return null;
    const wear = rec.length === WEAR_SIZE, L = wear ? wearLayout(2) : FULL;
    if (!wear && rec.length !== NPC_SIZE) return null;
    const get = wear ? (k, c) => rec.readInt16LE(L[k] + c * 2) : (k, c) => rec.readInt32LE(L[k] + c * 4);
    const actions = [], pics = new Map();
    for (let a = 0; a < 40; a++) {
      let n = wear ? 10 : Math.min(rec.readInt32LE(FULL.counts + a * 4), 400 - a * 10);
      if (wear) while (n > 0 && !get('pic', a * 10 + n - 1) && !get('w', a * 10 + n - 1)) n--;
      if (n <= 0) continue;
      const frames = [];
      for (let f = 0; f < n; f++) {
        const cell = a * 10 + f, w = get('w', cell), h = get('h', cell), number = get('pic', cell), pic = picPath(type, number);
        if (pic) pics.set(pic, (pics.get(pic) ?? 0) + 1);
        const ticks = wear ? 10 : get('delay', cell);
        frames.push({ x: get('x', cell), y: get('y', cell), w, h, ox: get('ox', cell) - Math.trunc(w / 2), oy: get('oy', cell) - Math.trunc(h / 2), delay: Math.max(1, Math.round(ticks * TICK)), ticks, pic, number, cell });
      }
      actions.push({ index: a, name: actionName(a, type), max: wear ? 10 : room(rec, a), frames });
    }
    if (!actions.length) return null;
    const rest = type === 'npc' ? [4, 31] : [31, 4]; // only monsters have 4, and 31 is a single picture for many of them
    const rank = a => rest.includes(a.index) ? rest.indexOf(a.index) - 2 : a.index;
    actions.sort((a, b) => rank(a) - rank(b));
    const first = actions[0].frames.find(f => f.pic)?.pic ?? [...pics.keys()][0] ?? null;
    return { type, id, pic: first, pics: [...pics.keys()], path: at.path, table, index, layers: at.layers?.length ?? 1, actions };
  }
  app.get('/api/sprite', ({ query }) => ({ sprite: sprite(query.type ?? 'npc', +query.id, +query.layer || 0) }));
  /** The records which hold an object's animation: [{ label, path, table, index, pics }]. pics: beginning of the names of its pictures */
  app.get('/api/spritesources', ({ query }) => {
    const type = query.type ?? 'npc', id = +query.id, at = locate(type, id), pics = `picdata/${PIC[type]}_`;
    const table = p => docs.open(p).format.tables[0].id;
    if (type !== 'wear') return at.path ? [{ label: 'Animation', path: at.path, table: table(at.path), index: at.index, pics }] : [];
    const out = (at.layers ?? []).map((index, i) => ({ label: at.layers.length > 1 ? `Layer ${i + 1}` : 'Worn', path: WEAR, table: table(WEAR), index, pics }));
    for (const [f, label] of [['eyeframedata', 'Own animation'], ['eyeframedataA', 'Own animation, layer 1'], ['eyeframedataB', 'Own animation, layer 2'], ['eyeframedataC', 'Own animation, layer 3'], ['T', 'Timing'], ['shop', 'Timing']]) {
      const p = one(`value/${f}_${id}.dat`);
      if (p) out.push({ label, path: p, table: table(p), index: 0, pics });
    }
    return out;
  });
  /** Everything a type can have: [{ id, name, has }]. has is false for objects without an animation */
  app.get('/api/sprites', ({ query }) => {
    const type = query.type ?? 'npc';
    if (type === 'wear') {
      const names = docs.names('item');
      return [...new Set(wearSlots(ws.read(ITEMS)).filter(Boolean).map(s => s.item))].sort((a, b) => a - b).map(id => ({ id, name: names[id] ?? '', has: true }));
    }
    if (type !== 'npc') {
      const re = new RegExp(`^value/${type}data_(\\d+)\\.dat$`, 'i');
      return ws.list().map(f => re.exec(f.path)?.[1]).filter(Boolean).map(id => ({ id: +id, name: type === 'character' ? ['', 'Character', 'Character (old, unused)'][id] ?? '' : docs.name(type, id), has: true }));
    }
    const names = docs.names('npc');
    return docs.open(NPC).tables.records.map((r, id) => ({ id, name: names[id] ?? '', has: r.readInt32LE(0) !== 0 })).filter(x => x.has || names[x.id]);
  });
  /** Inventory picture of all items: { id: [x, y, w, h, sheet] } */
  app.get('/api/icons', () => docs.memo('icons', [ITEMS], () => Object.fromEntries(itemRecords(ws.read(ITEMS)).map(r => [r.readInt32LE(0), [388, 392, 396, 400, 404].map(o => r.readInt32LE(o))]))));
}
