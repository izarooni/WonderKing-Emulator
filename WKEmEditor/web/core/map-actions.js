// Changes to the objects of a map: copy, paste, add, delete, order. Every function is one undo step.
import { edit, editMany, get, nameOf, post } from './api.js';
import { h, toast } from './ui.js';
import { pick } from './picker.js';
import { KINDS, MAP_LAYER, keyOf, parseKey } from './map-model.js';
import { choosePicture } from './map-tiles.js';
import { isTransparent } from './map-render.js';

const MARK = 'wkem-map';
let last = null; // reading the system clipboard may be refused
const count = n => n === 1 ? '1 object' : `${n} objects`;
/** What the selection is called in the undo list */
export const describe = (model, keys) => keys.length === 1 ? model.label(keys[0]) : count(keys.length);
function byKind(keys) {
  const out = new Map();
  for (const k of keys) { const { kind, index } = parseKey(k); if (!out.has(kind)) out.set(kind, []); out.get(kind).push(index); }
  for (const l of out.values()) l.sort((a, b) => a - b);
  return out;
}
/** Runs operations on several kinds of one map: [{ kind, op }]. Returns the keys of the inserted objects */
async function run(model, list, label) {
  const paths = new Map(), kinds = new Map();
  for (const { kind, op } of list) {
    const p = model.path(kind);
    if (!p) throw new Error('This map has no file for NPCs and portals');
    if (!paths.has(p)) { paths.set(p, []); kinds.set(p, []); }
    paths.get(p).push({ table: kind, ...op });
    if (op.op === 'insert') for (const _ of op.records) kinds.get(p).push(kind);
  }
  const { results } = await editMany([...paths].map(([path, ops]) => ({ path, ops })), label);
  return results.flatMap((r, n) => (r.inserted ?? []).map((index, i) => keyOf([...kinds.values()][n][i], index)));
}

export const setMany = (model, changes, label) => run(model, changes.map(({ key, values }) => { const { kind, index } = parseKey(key); return { kind, op: { op: 'set', index, values } }; }), label);

// ---- clipboard. Works between maps and browser tabs
async function records(model, keys) {
  const out = [];
  for (const [kind, indexes] of byKind(keys)) {
    const hex = await get('map/records', { path: model.path(kind), table: kind, indexes: indexes.join() });
    indexes.forEach((index, i) => { const o = model.lists[kind][index]; out.push({ kind, hex: hex[i], ...(kind !== 'backgrounds' && { x: o.x, y: o.y }) }); });
  }
  return out;
}
export async function copy(model, keys) {
  if (!keys.length) throw new Error('Select something first');
  last = { type: MARK, map: model.id, items: await records(model, keys) };
  await navigator.clipboard?.writeText(JSON.stringify(last)).catch(() => {});
  toast(`Copied ${describe(model, keys)}`);
}
async function clipboard() {
  try { const c = JSON.parse(await navigator.clipboard.readText()); if (c?.type === MARK && Array.isArray(c.items)) return c; } catch { /* not ours, or not allowed */ }
  return last;
}
/** at: [x, y] for the upper left corner of what was copied, or null for the same place as before */
export async function paste(model, at) {
  const c = await clipboard();
  if (!c?.items.length) throw new Error('Nothing has been copied from a map yet');
  return insert(model, c.items, at, `Paste ${count(c.items.length)}`);
}
function insert(model, items, at, label) {
  const placed = items.filter(i => i.x !== undefined);
  const dx = at && placed.length ? at[0] - Math.min(...placed.map(i => i.x)) : 0, dy = at && placed.length ? at[1] - Math.min(...placed.map(i => i.y)) : 0;
  const groups = new Map();
  for (const i of items) { if (!KINDS[i.kind]) throw new Error('The copied objects are unknown'); if (!groups.has(i.kind)) groups.set(i.kind, []); groups.get(i.kind).push(i); }
  return run(model, [...groups].map(([kind, l]) => ({ kind, op: { op: 'insert', records: l.map(i => ({ hex: i.hex, ...(i.x !== undefined && { values: { x: Math.round(i.x + dx), y: Math.round(i.y + dy) } }) })) } })), label);
}
export async function duplicate(model, keys) {
  if (!keys.length) throw new Error('Select something first');
  const items = await records(model, keys), placed = items.filter(i => i.x !== undefined);
  return insert(model, items, placed.length ? [Math.min(...placed.map(i => i.x)) + 16, Math.min(...placed.map(i => i.y)) + (placed.every(i => i.kind === 'spawns') ? 0 : 16)] : null, `Duplicate ${describe(model, keys)}`);
}
export async function remove(model, keys, verb = 'Delete') {
  if (!keys.length) throw new Error('Select something first');
  const kinds = byKind(keys), ops = [], layers = kinds.get('backgrounds');
  if (layers) { // animations name their layer by its number
    const gone = new Set(kinds.get('animations') ?? []);
    model.lists.animations.forEach((a, index) => {
      if (a.layer >= MAP_LAYER || a.layer >= model.lists.backgrounds.length || gone.has(index)) return;
      if (layers.includes(a.layer)) return void gone.add(index);
      const before = layers.filter(l => l < a.layer).length;
      if (before) ops.push({ kind: 'animations', op: { op: 'set', index, values: { layer: a.layer - before } } });
    });
    if (gone.size) kinds.set('animations', [...gone]);
  }
  for (const [kind, indexes] of kinds) ops.push({ kind, op: { op: 'delete', indexes } });
  await run(model, ops, `${verb} ${describe(model, keys)}`);
}

// ---- order and kind
/** Later tiles cover earlier ones. Returns the new keys */
export async function reorder(model, keys, front) {
  const ops = [], out = [];
  for (const [kind, idx] of byKind(keys)) {
    const n = model.lists[kind].length;
    if (front) idx.forEach((index, k) => { ops.push({ kind, op: { op: 'move', index: index - k, to: n - 1 } }); out.push(keyOf(kind, n - idx.length + k)); });
    else [...idx].reverse().forEach((index, k) => { ops.push({ kind, op: { op: 'move', index: index + k, to: 0 } }); out.push(keyOf(kind, k)); });
  }
  await run(model, ops, front ? 'Bring to front' : 'Send to back');
  return out;
}
export const OTHER_SIDE = { tiles: 'tilesFront', tilesFront: 'tiles', animations: 'animationsFront', animationsFront: 'animations' };
/** Between scenery which is always behind the characters and objects which can cover them */
export async function switchSide(model, keys) {
  const items = await records(model, keys), kinds = byKind(keys);
  if (model.lists.animations.some((a, i) => a.layer < MAP_LAYER && keys.includes(keyOf('animations', i)))) throw new Error('Animations of a background layer can\'t be moved. Set their layer to 10 first');
  return run(model, [...[...kinds].map(([kind, indexes]) => ({ kind, op: { op: 'delete', indexes } })),
    ...[...kinds.keys()].map(kind => ({ kind: OTHER_SIDE[kind], op: { op: 'insert', records: items.filter(i => i.kind === kind).map(i => ({ hex: i.hex })) } }))], 'Change side');
}

// ---- adding
const add = (model, kind, values, label) => run(model, [{ kind, op: { op: 'insert', records: [{ values }] } }], label);
/** Map pictures parts this map uses already, for the picture dialog */
const usedParts = model => (picture, transparent) => {
  const out = new Map(), put = (x, y, w, h) => out.set([x, y, w, h].join(), { x, y, w, h }), { lists } = model;
  for (const t of [...lists.tiles, ...lists.tilesFront]) if (t.picture === picture && (t.format === 1) === transparent) put(t.srcX, t.srcY, t.w, t.h);
  for (const a of [...lists.animations, ...lists.animationsFront]) if (isTransparent(a.type) === transparent) for (const f of a.frames) if (f.picture === picture) put(f.srcX, f.srcY, a.w, a.h);
  lists.backgrounds.forEach((b, i) => { if (i > 0 === transparent) for (const p of b.parts) if (p.picture === picture) put(p.srcX, p.srcY, p.w, p.h); });
  return [...out.values()];
};
/** Each returns the keys of the new objects, or null when cancelled. at: middle of the new object */
export const ADD = {
  async spawn(model, [x, y]) {
    const npc = await pick('npc');
    if (!npc) return null;
    const like = model.lists.spawns.find(s => s.npc === npc), w = like?.w ?? 200, hh = like?.h ?? 80, ground = model.groundAt(x, y - 40, y + 400);
    return add(model, 'spawns', { npc, x: Math.round(x - w / 2), y: Math.round((ground ?? y + hh / 2) - hh + 2), w, h: hh, respawn: like?.respawn ?? 0 }, `Add ${nameOf('npc', npc) || `NPC ${npc}`}`);
  },
  async portal(model, [x, y]) {
    const to = await pick('map');
    if (!to) return null;
    return add(model, 'portals', { 'destinations.0': to, x: x - 55, y: y - 62 }, `Add a portal to ${nameOf('map', to)}`);
  },
  returnPoint: (model, [x, y]) => add(model, 'returnPoints', { x: x - 50, y: y - 50 }, 'Add a return point'),
  effect: (model, [x, y]) => add(model, 'effects', { x, y, w: 100, h: 100 }, 'Add an effect'),
  floor: (model, [x, y]) => add(model, 'footholds', { x: x - 100, y }, 'Add ground'),
  slopeUp: (model, [x, y]) => add(model, 'footholds', { type: 1, x: x - 100, y: y - 50, h: 100 }, 'Add a slope'),
  slopeDown: (model, [x, y]) => add(model, 'footholds', { type: 2, x: x - 100, y: y - 50, h: 100 }, 'Add a slope'),
  ceiling: (model, [x, y]) => add(model, 'footholds', { type: 6, x: x - 100, y: y - 12 }, 'Add a ceiling'),
  async background(model) {
    const first = !model.lists.backgrounds.length, p = await choosePicture({ title: 'New background layer', transparent: !first, fixedKind: true, used: usedParts(model) });
    return p && add(model, 'backgrounds', { w: model.info.width, h: model.info.height, parts: [{ x: 0, y: 0, w: p.w, h: p.h, srcX: p.x, srcY: p.y, picture: p.picture }] }, 'Add a background layer');
  },
  async picture(model, [x, y], kind = 'tiles') {
    const like = model.lists[kind].at(-1), src = like?.frames ? like.frames[0] : like;
    const p = await choosePicture({ title: `New ${KINDS[kind].one.toLowerCase()}`, picture: src?.picture, transparent: like ? isTransparent(like.frames ? like.type : like.format) : true, used: usedParts(model) });
    if (!p) return null;
    const place = { x: Math.round(x - p.w / 2), y: Math.round(y - p.h / 2), w: p.w, h: p.h }, part = { srcX: p.x, srcY: p.y, picture: p.picture };
    return add(model, kind, KINDS[kind].picture === 'tile' ? { ...place, ...part, format: p.transparent ? 1 : 0 } : { ...place, type: p.transparent ? 1 : 0, layer: MAP_LAYER, frames: [{ ...part, delay: 10 }] }, `Add ${KINDS[kind].one.toLowerCase()}`);
  },
};
/** Another part of a picture for a tile, a new frame for an animation */
export async function changePicture(model, key) {
  const { kind, index } = parseKey(key), o = model.get(key), tile = KINDS[kind].picture === 'tile', src = tile ? o : o.frames.at(-1) ?? { picture: 1, srcX: 0, srcY: 0 };
  const p = await choosePicture({ title: tile ? 'Picture of the tile' : 'New frame', label: tile ? undefined : 'Add as frame', picture: src.picture, transparent: isTransparent(tile ? o.format : o.type), fixedKind: !tile, rect: { x: src.srcX, y: src.srcY, w: o.w, h: o.h }, used: usedParts(model) });
  if (!p) return;
  const part = { srcX: p.x, srcY: p.y, picture: p.picture };
  const values = tile ? { ...part, w: p.w, h: p.h, format: p.transparent ? 1 : 0 } : { frames: [...o.frames, { delay: src.delay ?? 10, ...part }], ...(!o.frames.length && { w: p.w, h: p.h }) };
  await edit(model.path(kind), { op: 'set', table: kind, index, values }, tile ? 'Change the picture' : 'Add a frame');
}
/** The file with the text shown when entering a map */
export async function addIntro(id) {
  const b = new Uint8Array(244), v = new DataView(b.buffer);
  v.setInt32(0, 20, true); // every original file has 20 there
  v.setInt32(4, id, true);
  await post('raw', b, { path: `value/warp_${id}.dat` });
}
