// One NPC or monster with everything that belongs to it: stats, drops, shop, quests, maps and looks.
// Used by the views npcs and monsters, and by the map view.
import { edit, editMany, get, isDirty, linkTo, nameOf, on, picUrl, setValues } from './api.js';
import { attempt, clear, dialog, h, toast } from './ui.js';
import { recordForm } from './form.js';
import { refInput } from './picker.js';
import { iconThumb, spritePlayer } from './sprite.js';

export const NPCS = 'value/basenpcstatdata.dat', SHOPS = 'value/baseshopdata.dat', SPRITES = 'value/npcdataSum.dat', ITEMS = 'value/baseitemdata.dat';
const QUESTS = 'value/SubSct2.dat', DIALOGUES = 'value/SubSct1.dat';
const SPRITE_SIZE = 17768, SPAWNS = /^value\/MopRejenData_(\d+)\.dat$/i, SHOPKEEPER = 2, MAX_ID = 999;
const MONSTER_TYPES = new Set([0, 1, 5, 7, 9, 10, 12, 15, 16]);
/** Whether the type of an NPC belongs into the list of monsters and objects */
export const isMonster = type => MONSTER_TYPES.has(type);

let typeNames = null;
/** { 0: 'Passive monster', ... } */
export async function npcTypes() { return typeNames ??= get('doc', { path: NPCS }).then(d => d.tables[0].fields.find(f => f.name === 'type').enum).catch(e => { typeNames = null; throw e; }); }

const rowOf = async (path, id, cols) => (await get('rows', { path, cols })).rows.find(r => r.key === id) ?? null;
/** Where a record with this id belongs in basenpcstatdata.dat, which is sorted */
const placeOf = async id => { const r = (await get('rows', { path: NPCS })).rows.find(x => x.key > id); return r?.index; };
const plural = (n, one, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

// ---- adding and deleting
export async function freeNpcIds(n, from = 1) {
  const used = new Set((await get('rows', { path: NPCS })).rows.map(r => r.key)), out = [];
  for (let i = from; out.length < n && i <= MAX_ID; i++) if (!used.has(i)) out.push(i);
  if (out.length < n) throw new Error(`Only ids up to ${MAX_ID} work, and there aren't enough free ones`);
  return out;
}
function littleEndian(id) { const b = new Uint8Array(4); new DataView(b.buffer).setInt32(0, id, true); return [...b].map(x => x.toString(16).padStart(2, '0')).join(''); }
/** Operation which gives an id the looks of another one. The sprite record repeats its id at 4. */
export async function spriteCopy(from, to) {
  const offset = from * SPRITE_SIZE, { hex } = await get('hex', { path: SPRITES, offset, length: SPRITE_SIZE });
  if (hex.length !== SPRITE_SIZE * 2) throw new Error(`There is no sprite record ${from}`);
  return { op: 'bytes', offset: to * SPRITE_SIZE, remove: SPRITE_SIZE, hex: hex.slice(0, 8) + littleEndian(to) + hex.slice(16) };
}
/** Asks for id and name and copies the NPC with its looks (and shop). Returns the new id or null */
export async function duplicateNpc(id, title = 'Duplicate') {
  const row = await rowOf(NPCS, id), shop = await rowOf(SHOPS, id), [free] = await freeNpcIds(1);
  if (!row) throw new Error(`There is no NPC ${id}`);
  const newId = h('input', { type: 'number', min: 1, max: MAX_ID, value: free }), name = h('input', { value: row.label, maxLength: 19 }), withShop = h('input', { type: 'checkbox', checked: true });
  return dialog({
    title: `${title} ${row.label}`, body: h('div.form', {}, h('p.muted', {}, 'The copy gets the same stats, drops and pictures.'),
      h('label.field', {}, h('span', {}, 'Name'), name), h('label.field', {}, h('span', {}, 'Id'), newId), shop && h('label.row', {}, withShop, 'Copy the shop too')),
    buttons: [{ label: 'Cancel', value: null }, { label: 'Create', primary: true, run: async () => {
      const to = +newId.value;
      if (!Number.isInteger(to) || to < 1 || to > MAX_ID) throw new Error(`The id must be from 1 to ${MAX_ID}`);
      if (nameOf('npc', to) || await rowOf(NPCS, to)) throw new Error(`Id ${to} is taken`);
      const { hex } = await get('row', { path: NPCS, index: row.index }), batch = [
        { path: NPCS, ops: [{ op: 'insert', index: await placeOf(to), records: [{ hex, values: { id: to, name: name.value } }] }] },
        { path: SPRITES, ops: [await spriteCopy(id, to)] }];
      if (shop && withShop.checked) {
        const s = await get('row', { path: SHOPS, index: shop.index }), old = await rowOf(SHOPS, to);
        batch.push({ path: SHOPS, ops: [...(old ? [{ op: 'delete', indexes: [old.index] }] : []), { op: 'insert', records: [{ hex: s.hex, values: { npc: to } }] }] });
      }
      await editMany(batch, `Add ${name.value}`);
      toast(`${name.value} has id ${to}`);
      return to;
    } }],
  });
}
/** rows: [{ index, key, label }]. Shows what refers to them and offers to remove spawns and shops too. Returns whether they were deleted */
export async function deleteNpcs(rows) {
  const refs = (await Promise.all(rows.map(r => get('refs', { type: 'npc', id: r.key })))).flat().filter(r => r.path.toLowerCase() !== NPCS.toLowerCase());
  const spawns = refs.filter(r => SPAWNS.test(r.path)), shops = refs.filter(r => r.path === SHOPS), others = refs.filter(r => !spawns.includes(r) && !shops.includes(r));
  const maps = new Set(spawns.map(r => r.path)), alsoSpawns = h('input', { type: 'checkbox', checked: true }), alsoShops = h('input', { type: 'checkbox', checked: true });
  const kinds = new Map();
  for (const r of others) kinds.set(r.formatTitle, [...(kinds.get(r.formatTitle) ?? []), r]);
  const title = rows.length === 1 ? `Delete ${rows[0].label || rows[0].key}?` : `Delete ${rows.length} NPCs?`;
  return dialog({
    title, body: h('div.col', {}, refs.length ? h('p', {}, 'Other files refer to it:') : h('p', {}, 'Nothing refers to it.'),
      spawns.length > 0 && h('label.row', {}, alsoSpawns, `Remove ${plural(spawns.length, 'spawn')} on ${plural(maps.size, 'map')}`),
      shops.length > 0 && h('label.row', {}, alsoShops, `Remove ${plural(shops.length, 'shop')}`),
      kinds.size > 0 && h('div', {}, h('p.warn', {}, 'These stay as they are and will point to nothing:'), h('ul', { style: { margin: '4px 0', maxHeight: '30vh', overflow: 'auto' } }, [...kinds].map(([k, list]) => h('li', {}, `${k}: ${[...new Set(list.map(r => r.label || r.key))].slice(0, 12).join(', ')}${list.length > 12 ? '…' : ''}`))))),
    buttons: [{ label: 'Cancel', value: false }, { label: 'Delete', danger: true, run: async () => {
      const batch = new Map([[NPCS, new Map([['records', new Set(rows.map(r => r.index))]])]]);
      for (const r of [...(alsoSpawns.checked ? spawns : []), ...(alsoShops.checked ? shops : [])]) {
        if (!batch.has(r.path)) batch.set(r.path, new Map());
        const tables = batch.get(r.path);
        if (!tables.has(r.table)) tables.set(r.table, new Set());
        tables.get(r.table).add(r.index);
      }
      await editMany([...batch].map(([path, tables]) => ({ path, ops: [...tables].map(([table, set]) => ({ op: 'delete', table, indexes: [...set] })) })), title.replace('?', ''));
      toast(`${title.replace('?', '').replace('Delete', 'Deleted')}. Ctrl+Z brings it back.`);
      return true;
    } }],
  });
}

// ---- items of a shop or drops
let itemClip = null;
let itemInfo = null;
on('change', () => { itemInfo = null; });
async function itemOf(id) { return ((itemInfo ??= get('rows', { path: ITEMS, cols: 'price,level' }).then(r => new Map(r.rows.map(x => [x.key, x.values]))))).then(m => m.get(id) ?? {}); }

/**
 * Editable list of items. columns: [{ name, label }] besides the item; save(rows, label) stages them.
 * Rows are selected like files: click, Ctrl, Shift. Cut, copy and paste work between shops and drops.
 */
function itemList({ columns, max, save, fresh }) {
  let rows = [], sel = new Set(), anchor = -1;
  const body = h('tbody'), info = h('span.muted');
  const put = (next, label, select = []) => attempt(async () => { sel = new Set(select); await save(next, label); });
  const chosen = () => [...sel].filter(i => i < rows.length).sort((a, b) => a - b);
  const need = () => { const s = chosen(); if (!s.length) throw new Error('Select an item first'); return s; };
  const at = () => sel.size ? Math.max(...sel) + 1 : rows.length;
  const insert = (i, add, label) => {
    if (rows.length + add.length > max) throw new Error(`The limit is ${max} items`);
    return put(rows.toSpliced(i, 0, ...add), label, add.map((_, n) => i + n));
  };
  const act = {
    add: async () => insert(at(), [await fresh()], 'Add item'),
    copy: () => { itemClip = need().map(i => ({ ...rows[i] })); toast(`Copied ${plural(itemClip.length, 'item')}`); },
    cut: () => { const s = need(); act.copy(); return put(rows.filter((_, i) => !s.includes(i)), 'Cut items'); },
    paste: async () => {
      if (!itemClip) throw new Error('No items have been copied yet');
      const add = await Promise.all(itemClip.map(async r => { const base = await fresh(r.item); return Object.fromEntries(['item', ...columns.map(c => c.name)].map(k => [k, r[k] ?? base[k] ?? 0])); }));
      return insert(at(), add, `Paste ${plural(add.length, 'item')}`);
    },
    duplicate: () => { const s = need(); return insert(s.at(-1) + 1, s.map(i => ({ ...rows[i] })), 'Duplicate items'); },
    remove: () => { const s = need(); return put(rows.filter((_, i) => !s.includes(i)), `Delete ${plural(s.length, 'item')}`); },
    move: by => {
      const s = need(), next = rows.slice();
      if (s[0] + by < 0 || s.at(-1) + by >= rows.length) return;
      for (const i of by < 0 ? s : [...s].reverse()) next.splice(i + by, 0, ...next.splice(i, 1));
      return put(next, 'Move items', s.map(i => i + by));
    },
  };
  const b = (label, run, title) => h('button.quiet', { type: 'button', title, onclick: () => attempt(run) }, label);
  const root = h('div.col', { tabIndex: 0, style: { outline: 'none' }, onkeydown: e => {
    if (e.target.matches('input, select, textarea')) return;
    const k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey;
    const run = ctrl ? { c: act.copy, x: act.cut, v: act.paste, d: act.duplicate, a: () => { sel = new Set(rows.keys()); mark(); } }[k]
      : e.altKey ? { arrowup: () => act.move(-1), arrowdown: () => act.move(1) }[k] : { delete: act.remove }[k];
    if (run) { e.preventDefault(); e.stopPropagation(); attempt(run); }
  } }, h('div.row', {}, b('Add item', act.add), b('Copy', act.copy, 'Ctrl+C'), b('Cut', act.cut, 'Ctrl+X'), b('Paste', act.paste, 'Ctrl+V'), b('Duplicate', act.duplicate, 'Ctrl+D'),
    b('Up', () => act.move(-1), 'Alt+Up'), b('Down', () => act.move(1), 'Alt+Down'), b('Delete', act.remove, 'Del'), info),
  h('div.scroll', {}, h('table.rows.npc-items', {}, h('thead', {}, h('tr', {}, h('th', {}, '#'), h('th'), h('th', {}, 'Item'), columns.map(c => h('th', {}, c.label)))), body)));
  const mark = () => [...body.children].forEach((tr, i) => { tr.classList.toggle('sel', sel.has(i)); tr.setAttribute('aria-selected', sel.has(i)); });
  const set = (i, name, value) => put(rows.with(i, { ...rows[i], [name]: value }), 'Change item', [i]);
  root.show = next => {
    const old = document.activeElement, cell = root.contains(old) ? [old.closest('tr')?.sectionRowIndex, [...old.closest('tr')?.querySelectorAll('input, button') ?? []].indexOf(old)] : null;
    rows = next;
    info.textContent = `${rows.length} of ${max}`;
    body.replaceChildren(...rows.map((r, i) => h('tr', { onclick: e => {
      if (e.target.closest('input, button, a')) return;
      if (e.shiftKey && anchor >= 0) sel = new Set(Array.from({ length: Math.abs(i - anchor) + 1 }, (_, n) => Math.min(i, anchor) + n));
      else if (e.ctrlKey || e.metaKey) { sel.has(i) ? sel.delete(i) : sel.add(i); anchor = i; } else { sel = new Set([i]); anchor = i; }
      root.focus({ preventScroll: true });
      mark();
    } }, h('td.muted.num', {}, String(i + 1)), h('td', {}, iconThumb('item', r.item, 28)), h('td', { style: { minWidth: '220px' } }, refInput('item', r.item, v => set(i, 'item', v), { min: 0 })),
    columns.map(c => h('td', {}, h('input', { type: 'number', value: r[c.name], 'aria-label': `${c.label} of ${nameOf('item', r.item) || r.item}`, style: { width: '96px' }, onchange: e => set(i, c.name, +e.target.value) }))))));
    if (!rows.length) body.append(h('tr', {}, h('td', { colSpan: 3 + columns.length }, h('p.muted', {}, 'No items yet.'))));
    mark();
    if (cell?.[0] >= 0) body.children[cell[0]]?.querySelectorAll('input, button')[cell[1]]?.focus({ preventScroll: true });
    else if (cell) root.focus({ preventScroll: true });
  };
  return root;
}

// ---- panel
let lastTab = 'stats';
const TABS = [['stats', 'Stats'], ['drops', 'Drops'], ['shop', 'Shop'], ['quests', 'Quests'], ['maps', 'Maps'], ['looks', 'Appearance']];

/**
 * npcPanel(id, { compact, tab, onadd(id), ondelete() }) -> element with dispose(). Follows changes made elsewhere.
 * compact: for narrow places such as the side of a map.
 */
export function npcPanel(id, { compact = false, tab, onadd, ondelete } = {}) {
  let index = -1, type = null, shown = null, part = null;
  if (tab) lastTab = tab;
  const title = h(compact ? 'h3' : 'h2'), sub = h('p.muted'), body = h('div', { style: { padding: '12px 0' } });
  const player = spritePlayer('npc', id, { width: compact ? 96 : 150, height: compact ? 84 : 120, scale: 1 });
  const tabs = h('div.tabs', { role: 'tablist', style: { padding: 0 } }, TABS.map(([k, t]) => h('button', { type: 'button', role: 'tab', dataset: { tab: k }, onclick: () => attempt(() => open(k)) }, t)));
  const root = h('div.npc-panel', { style: { padding: compact ? '10px' : '14px' } }, style(), h('div.row', { style: { flexWrap: 'nowrap', alignItems: 'flex-start' } }, h('div.checker', { style: { borderRadius: '6px', flex: 'none', overflow: 'hidden' } }, player),
    h('div.col.grow', { style: { gap: '4px' } }, title, sub, h('div.row', {}, compact ? h('a', { href: linkTo('npc', id) ?? `#/npcs/${id}` }, 'Open full page') : [
      h('button', { type: 'button', onclick: () => attempt(async () => { const n = await duplicateNpc(id); if (n) onadd?.(n); }) }, 'Duplicate…'),
      h('button.danger', { type: 'button', onclick: () => attempt(async () => { if (await deleteNpcs([{ index, key: id, label: nameOf('npc', id) }])) ondelete?.(); }) }, 'Delete…')]))), tabs, body);

  async function head() {
    const row = await rowOf(NPCS, id, 'type,level,rank');
    if (!row) { index = -1; part = null; shown = null; clear(title, `NPC ${id}`); clear(sub, 'This id has no record.'); disposeBody(); clear(body); root.classList.add('gone'); return false; }
    root.classList.remove('gone');
    const moved = row.index !== index;
    index = row.index;
    type = row.values.type;
    clear(title, row.label || h('span.muted', {}, 'No name'));
    clear(sub, [`Id ${id}`, (await npcTypes())[type] ?? `Type ${type}`, row.values.level ? `level ${row.values.level}` : ''].filter(Boolean).join(', '));
    return moved ? 'moved' : true;
  }
  const disposeBody = () => { for (const el of body.querySelectorAll('*')) el.dispose?.(); };
  async function open(k) {
    lastTab = shown = k;
    for (const t of tabs.children) { const is = t.dataset.tab === k; t.classList.toggle('on', is); t.setAttribute('aria-selected', is); }
    disposeBody();
    clear(body);
    part = await PARTS[k]({ id, index, type: () => type, compact });
    if (shown !== k || !root.isConnected && body.isConnected) return;
    clear(body, part.el);
    await part.update?.();
  }
  async function refresh() {
    const is = await head();
    if (!is) return;
    if (is === 'moved' || !part) await open(shown ?? lastTab);
    else await part.update?.();
  }
  const off = on('change', () => { if (root.isConnected) refresh().catch(e => console.error(e)); });
  root.dispose = () => { off(); player.dispose?.(); disposeBody(); };
  root.ready = attempt(refresh);
  root.npcId = id;
  return root;
}

const PARTS = {
  stats: ({ index }) => ({ el: recordForm({ path: NPCS, index, skip: ['id', 'Drops', 'Display'] }) }),
  drops: ({ index }) => {
    const list = itemList({ columns: [{ name: 'chance', label: 'Chance %' }, { name: 'quantity', label: 'Amount' }], max: 20, fresh: async (item = 1) => ({ item, chance: 10, quantity: 1 }), save: (drops, label) => setValues(NPCS, 'records', index, { drops }, label) });
    return { el: h('div.col', { style: { gap: '16px' } }, recordForm({ path: NPCS, index, only: ['moneyMin', 'moneyMax', 'moneyChance'] }), list),
      update: async () => list.show((await get('row', { path: NPCS, index })).values.drops) };
  },
  shop: ({ id, index, type }) => {
    const el = h('div.col');
    let shop = null, list = null;
    const values = () => get('row', { path: SHOPS, index: shop.index }).then(r => r.values);
    return { el, update: async () => {
      const next = await rowOf(SHOPS, id), had = !!shop;
      shop = next;
      const hint = shop && type() !== SHOPKEEPER && h('div.row', {}, h('span.warn', {}, 'The shop window opens only for the type Shopkeeper.'), h('button', { type: 'button', onclick: () => attempt(() => setValues(NPCS, 'records', index, { type: SHOPKEEPER }, 'Make shopkeeper')) }, 'Make shopkeeper'));
      if (!shop) {
        list = null;
        clear(el, h('p.muted', {}, 'This NPC sells nothing.'), h('div.row', {}, h('button', { type: 'button', onclick: () => attempt(() => editMany([
          { path: SHOPS, ops: [{ op: 'insert', records: [{ values: { npc: id } }] }] }, ...(type() === SHOPKEEPER ? [] : [{ path: NPCS, ops: [{ op: 'set', index, values: { type: SHOPKEEPER } }] }])], `Create the shop of ${nameOf('npc', id)}`)) }, 'Create shop')));
        return;
      }
      if (!had || !list) list = itemList({ columns: [{ name: 'bundle', label: 'Bundle' }, { name: 'price', label: 'Price' }, { name: 'level', label: 'Level' }], max: 150,
        fresh: async (item = 1) => { const i = await itemOf(item); return { item, bundle: 1, price: i.price ?? 0, level: i.level ?? 0 }; }, save: (stock, label) => setValues(SHOPS, 'records', shop.index, { stock }, label) });
      const bar = h('div.row', {}, hint, h('span.spacer'), h('button.danger', { type: 'button', onclick: () => attempt(async () => { await edit(SHOPS, { op: 'delete', indexes: [shop.index] }, `Delete the shop of ${nameOf('npc', id)}`); toast('Deleted the shop. Ctrl+Z brings it back.'); }) }, 'Delete shop'));
      const v = await values();
      if (list.parentNode === el) el.firstChild.replaceWith(bar); else clear(el, bar, list);
      list.show(v.stock);
    } };
  },
  quests: ({ id }) => {
    const el = h('div.col', {}, h('p.muted', {}, 'Loading…'));
    return { el, update: async () => {
      const refs = (await get('refs', { type: 'npc', id })).filter(r => /^(quests|dialogues|partTimeJobs|jobDialogues)$/.test(r.format));
      const roles = new Map(), others = [], add = (quest, role) => { if (quest > 0) roles.set(quest, (roles.get(quest) ?? new Set()).add(role)); };
      const talks = refs.filter(r => r.format === 'dialogues' && r.table === 'talks'), used = new Set(talks.map(r => r.index));
      if (used.size) for (const { index, label, values: v } of (await get('rows', { path: DIALOGUES, table: 'talks', cols: 'npc,quest,finishNpc,during,completes' })).rows) {
        if (!used.has(index)) continue;
        const here = v.npc === id;
        if (v.quest) { if (here) add(v.quest, 'starts'); if (v.finishNpc === id) add(v.quest, 'ends'); }
        else if (here && v.during) add(v.during, 'continues');
        else if (here && v.completes) add(v.completes, 'ends');
        else if (here) others.push(label.replace(/^.*?: /, ''));
      }
      for (const r of refs) {
        if (r.format === 'quests') add(r.key, r.field.startsWith('kills') ? 'kills' : 'starts');
        else if (r.format !== 'dialogues') others.push(`${r.formatTitle}: ${r.label || r.key}`);
      }
      const link = q => h('a', { href: linkTo('quest', q) ?? `#/files/${QUESTS}` }, nameOf('quest', q) || `Quest ${q}`);
      const what = { starts: 'Starts here', continues: 'Talks during it', ends: 'Ends here', kills: 'To be defeated' };
      clear(el, roles.size ? h('table.rows', {}, h('thead', {}, h('tr', {}, h('th', {}, 'Quest'), h('th', {}, 'What it does'))),
        h('tbody', {}, [...roles].sort((a, b) => a[0] - b[0]).map(([q, set]) => h('tr', {}, h('td', {}, link(q), h('span.muted', {}, `  ${q}`)), h('td', {}, Object.keys(what).filter(k => set.has(k)).map(k => what[k]).join(', '))))))
        : h('p.muted', {}, 'No quest uses this NPC.'),
      others.length > 0 && h('section', {}, h('h4', {}, 'Other talks'), h('ul', { style: { margin: '4px 0', paddingLeft: '18px' } }, [...others.reduce((m, x) => m.set(x, (m.get(x) ?? 0) + 1), new Map())].map(([x, n]) => h('li', {}, n > 1 ? `${x} (${n})` : x)))));
    } };
  },
  maps: ({ id }) => {
    const el = h('div.col');
    return { el, update: async () => {
      const maps = new Map();
      for (const r of await get('refs', { type: 'npc', id })) { const m = SPAWNS.exec(r.path); if (m) maps.set(+m[1], (maps.get(+m[1]) ?? 0) + 1); }
      clear(el, maps.size ? h('table.rows', {}, h('thead', {}, h('tr', {}, h('th', {}, 'Map'), h('th', {}, 'Spawns'))), h('tbody', {}, [...maps].sort((a, b) => a[0] - b[0]).map(([m, n]) => h('tr', {}, h('td', {}, linkTo('map', m) ? h('a', { href: linkTo('map', m) }, nameOf('map', m) || `Map ${m}`) : nameOf('map', m) || `Map ${m}`, h('span.muted', {}, `  ${m}`)), h('td', {}, String(n)))))) : h('p.muted', {}, 'It is not placed on any map.'),
        h('p.muted', {}, 'Open a map to place, move or remove it there.'));
    } };
  },
  looks: ({ id, index, compact }) => {
    const picture = h('div'), more = h('div.col');
    const extra = [['value/npcsoundcountdata.dat', 'sounds', 'Sounds'], ['value/npcrectdata.dat', 'rects', 'Extra hit areas']], open = new Map();
    return { el: h('div.col', { style: { gap: '16px' } }, h('div.row', {}, h('a.button', { href: `#/sprites/npc/${id}` }, 'Edit frames and picture')), recordForm({ path: NPCS, index, only: ['Display'] }), picture, more), update: async () => {
      const talk = (await get('row', { path: NPCS, index })).values.talkPicture, name = `picdata/npctalk_${String(talk).padStart(3, '0')}`;
      const path = [33, 42, 71, 74].includes(talk) ? `${name}_8b.dat` : `${name}.dat`; // [005C5330]
      clear(picture, talk > 0 && [h('p.muted', {}, `Conversation picture ${path}${isDirty(path) ? ' (changed)' : ''}`), h('img.checker', { src: picUrl(path), alt: 'Conversation picture', style: { maxWidth: '100%', maxHeight: compact ? '180px' : '320px' }, onerror: e => e.target.replaceWith(h('p.warn', {}, 'This picture doesn\'t exist.')) })]);
      for (const [p, field, title] of extra) {
        const row = await rowOf(p, id), was = open.get(p);
        if (was && was.index === (row?.index ?? -1)) continue;
        was?.el.querySelectorAll('.form').forEach(f => f.dispose?.());
        const box = h('section', {}, h('h4', {}, title), row ? recordForm({ path: p, index: row.index, only: [field] })
          : h('button', { type: 'button', onclick: () => attempt(() => edit(p, { op: 'insert', records: [{ values: { npc: id } }] }, `Add ${title.toLowerCase()}`)) }, `Add ${title.toLowerCase()}`));
        was ? was.el.replaceWith(box) : more.append(box);
        open.set(p, { index: row?.index ?? -1, el: box });
      }
    } };
  },
};
const style = () => h('style', {}, `.npc-items tr.sel td { background: var(--accent-bg); } .npc-items tbody tr { cursor: default; } .npc-items td:first-child { width: 34px; } .npc-panel .tabs { padding: 0; } .npc-panel .tabs button { padding: 8px 7px; } .npc-panel.gone :is(.tabs, button) { display: none; }`);
