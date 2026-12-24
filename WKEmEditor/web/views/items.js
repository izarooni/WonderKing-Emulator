// Items: list with icons, everything about one item, its icon and where it is used.
import { get, nameOf, on, routes, setValues } from '../core/api.js';
import { attempt, clear, h, toast } from '../core/ui.js';
import { recordGrid } from '../core/grid.js';
import { optionsOf, recordForm } from '../core/form.js';
import { iconThumb, loadPicture, spritePlayer } from '../core/sprite.js';
import { pasteImage, placeImage, readPixels, replaceRegion, writePixels } from '../core/image-edit.js';
import { askIfUsed, newIds, usedBy } from '../core/usage.js';

const PATH = 'value/baseitemdata.dat', TABLE = 'records', MAX_ID = 6499, CELL = 32, SHEET = 512;
routes.item = id => `#/items/${id}`;

const GROUPS = ['Rules', 'Requirements', 'Wearing', 'Attack', 'Stats and defense', 'Using it', 'Recipe'];
// kept while moving between views
const filters = { kind: '', type: '', job: '' }, opened = new Map(GROUPS.map(g => [g, null]));

const CSS = `
.items { grid-template-columns: minmax(300px, 400px) minmax(0, 1fr) !important; }
.items-head { display: flex; gap: 14px; align-items: center; padding: 14px 16px; border-bottom: 1px solid var(--line); }
.items-head .checker { border-radius: 6px; padding: 4px; line-height: 0; }
.items-body { display: grid; gap: 10px; padding: 14px 16px 32px; max-width: 1100px; }
.items-body details > summary { cursor: pointer; font-weight: 600; } .items-body details[open] > summary { margin-bottom: 10px; }
.items-body summary .muted { font-weight: 400; margin-left: 6px; }
.items-body .form fieldset { border: 0; padding: 0; } .items-body .form legend { display: none; }
.items-icon { display: grid; grid-template-columns: minmax(0, 512px) minmax(220px, 1fr); gap: 16px; align-items: start; }
.items-sheet { position: relative; width: 100%; max-width: 512px; aspect-ratio: 1; cursor: crosshair; border-radius: 6px; overflow: hidden; }
.items-sheet canvas { position: absolute; inset: 0; width: 100%; height: 100%; }
@media (max-width: 1100px) { .items-icon { grid-template-columns: minmax(0, 1fr); } }
@media (max-width: 800px) { .items { grid-template-columns: minmax(0, 1fr) !important; } }`;

export default {
  id: 'items', title: 'Items', order: 30,
  async mount(el, params) {
    const doc = await get('doc', { path: PATH }), field = n => doc.tables[0].fields.find(f => f.name === n);
    const typeName = Object.fromEntries(optionsOf(field('type').enum));
    let facts = new Map(), shown = null;
    const main = h('section.main');

    async function loadFacts() {
      const r = await get('rows', { path: PATH, table: TABLE, cols: 'kind,type,job1' });
      facts = new Map(r.rows.map(x => [x.index, x.values]));
    }
    await loadFacts();
    const choice = (key, label, f) => {
      const count = Map.groupBy([...facts.values()], v => v[f.name]);
      const s = h('select', { 'aria-label': label, style: { flex: '1 1 90px' }, onchange: () => { filters[key] = s.value; grid.reload(); } }, h('option', { value: '' }, label),
        optionsOf(f.enum).filter(([v]) => count.has(v)).sort((a, b) => a[1].localeCompare(b[1])).map(([v, t]) => h('option', { value: v, selected: String(v) === filters[key] }, `${t} (${count.get(v).length})`)));
      return s;
    };
    const has = (key, v) => filters[key] === '' || String(v) === filters[key];
    const grid = recordGrid({
      path: PATH, table: TABLE, format: 'items', nameLabel: 'Item',
      columns: [{ name: 'type', label: 'Type', width: '110px', render: v => typeName[v] ?? `type ${v}` }, { name: 'level', label: 'Level', width: '38px', num: true, render: v => v || '' }],
      icon: r => iconThumb('item', r.key, 24),
      filter: r => { const v = facts.get(r.index); return !v || has('kind', v.kind) && has('type', v.type) && has('job', v.job1); },
      onopen: r => { if (!r) show(null); else if (location.hash !== routes.item(r.key)) location.hash = routes.item(r.key); else show(r); },
      prepare: newIds(PATH, TABLE, 'id', MAX_ID), confirmDelete: askIfUsed('item', 'item'),
    });
    const filterBar = h('div.bar', {}, choice('kind', 'All kinds', field('kind')), choice('type', 'All types', field('type')), choice('job', 'All classes', field('job1')));
    el.append(h('style', {}, CSS), h('div.split.items', {}, h('aside.side', {}, filterBar, grid), main));
    const off = on('change', () => loadFacts().then(() => el.isConnected && grid.reload()).catch(() => {}));
    await grid.ready;
    open(params);

    function open([id]) {
      const r = id !== undefined && grid.rows.find(x => String(x.key) === id);
      if (r) { grid.reveal(id); show(r); }
      else if (id !== undefined) { shown = null; clear(main, h('p.empty', {}, `There is no item ${id}.`)); }
      else show(null);
    }
    function show(row) {
      if (row && shown && shown.key === row.key && shown.index === row.index && main.isConnected && main.firstChild) return;
      for (const e of main.querySelectorAll('*')) e.dispose?.();
      shown = row;
      if (!row) return void clear(main, h('p.empty', {}, 'Choose an item on the left. Ctrl and Shift select several, which can be copied, cut, pasted, duplicated or deleted together.'));
      main.scrollTop = 0;
      clear(main, itemPage(row, doc));
    }
    return {
      update: async p => { if (p[0] !== undefined && !grid.rows.some(x => String(x.key) === p[0])) await grid.reload(); open(p); },
      dispose: off,
    };
  },
};

function itemPage(row, doc) {
  const at = { path: PATH, table: TABLE, index: row.index }, fields = doc.tables[0].fields;
  const title = h('h2'), sub = h('span.muted'), uses = h('span.muted');
  const form = only => recordForm({ ...at, only: [only] });
  const used = usedBy('item', row.key, { oncount: n => { uses.textContent = n ? `${n} places` : 'nowhere'; } });
  const sections = GROUPS.map(g => {
    const note = h('span.muted'), d = h('details.panel', { ontoggle: () => { if (d.open && d.children.length === 1) d.append(form(g)); } }, h('summary', { onclick: () => opened.set(g, !d.open) }, g, note));
    return { g, d, note };
  });
  const page = h('div', {},
    h('header.items-head', {}, h('div.checker', {}, iconThumb('item', row.key, 64)), h('div.col.grow', { style: { gap: '2px' } }, title, sub)),
    h('div.items-body', {}, h('section.panel', {}, form('General')), sections.map(s => s.d),
      h('details.panel', { open: true }, h('summary', {}, 'Icon'), iconSection(row, at)),
      h('details.panel', { open: true }, h('summary', {}, 'Used by', uses), used)));
  let wearing = null, first = true;
  async function draw() {
    const { values: v } = await get('row', at);
    title.textContent = v.name || `Item ${v.id}`;
    const type = Object.fromEntries(optionsOf(fields.find(f => f.name === 'type').enum))[v.type];
    sub.textContent = [`Id ${v.id}`, type, v.level && `level ${v.level}`, v.cash && 'paid item'].filter(Boolean).join(' · ');
    for (const { g, d, note } of sections) {
      const n = fields.filter(f => f.group === g && !f.hidden && [v[f.name]].flat().some(x => typeof x === 'object' ? true : !!x)).length;
      note.textContent = n ? `${n} set` : 'nothing set';
      if (first) d.open = opened.get(g) ?? n > 0;
    }
    first = false;
    const worn = v.textures.some(Boolean), box = sections.find(s => s.g === 'Wearing').d;
    if (worn && !wearing) box.after(wearing = h('details.panel', {}, h('summary', { onclick: () => { if (!wearing.open && wearing.children.length === 1) wearing.append(looks(row.key, v.textures)); } }, 'How it looks when worn')));
    else if (!worn && wearing) { for (const e of wearing.querySelectorAll('*')) e.dispose?.(); wearing.remove(); wearing = null; }
  }
  const off = on('change', () => { if (page.isConnected) draw().catch(() => {}); });
  page.dispose = off;
  attempt(draw);
  return page;
}

const looks = (id, textures) => h('div.row', { style: { alignItems: 'flex-start' } }, textures.map((on, layer) => on ? h('div.col', {}, h('span.muted', {}, `Layer ${layer + 1}`), spritePlayer('wear', id, { layer, scale: 2, width: 200, height: 160 })) : null),
  h('a', { href: '#/assets' }, 'Edit the pictures'));

/** Pictures side by side on the sheet. The first is the icon, items on the ground go through all of them [0043DD80] */
const frameCount = v => v.type === 100 ? 8 : [3876, 3890, 3891].includes(v.id) ? 4 : 2;

/** The sheet with the item's icon marked. A click takes the 32 x 32 place under the pointer. */
function iconSection(row, at) {
  const picture = h('canvas.pixel', { width: SHEET, height: SHEET }), marks = h('canvas', { width: SHEET, height: SHEET });
  const sheet = h('div.items-sheet.checker', { title: 'Click a place to use it as the icon', onclick: choose }, picture, marks), note = h('p.muted');
  let v = null, others = [], places = new Map();
  const file = () => `picdata/itempic_${v.sheet}.dat`, rect = () => ({ path: file(), x: v.iconX, y: v.iconY, w: v.iconW, h: v.iconH });
  const which = h('select', { 'aria-label': 'Picture', onchange: () => mark() });
  const usable = (frame = +which.value || 0) => { if (!(v.sheet > 0 && v.iconW > 0 && v.iconH > 0)) throw new Error('The item has no icon yet. Choose a sheet and a place first.');
    const r = rect(), x = r.x + frame * r.w;
    if (x + r.w > SHEET) throw new Error('The sheet ends before this picture. Use another place.');
    return { ...r, x };
  };
  const mark = () => {
    const m = marks.getContext('2d'), w = v.iconW, d = v.iconH;
    m.clearRect(0, 0, SHEET, SHEET);
    if (!(v.sheet > 0 && w > 0)) return;
    m.fillStyle = '#0008';
    m.fillRect(0, 0, SHEET, SHEET);
    m.clearRect(v.iconX, v.iconY, w * frameCount(v), d);
    m.strokeStyle = '#f071b8';
    m.lineWidth = 2;
    m.setLineDash([4, 4]);
    m.strokeRect(v.iconX - 1, v.iconY - 1, w * frameCount(v) + 2, d + 2);
    m.setLineDash([]);
    m.strokeRect(v.iconX - 1 + w * (+which.value || 0), v.iconY - 1, w + 2, d + 2);
  };
  /** The second picture is the icon with a light edge */
  async function outline() {
    const px = await readPixels(file(), usable(0)), out = new ImageData(new Uint8ClampedArray(px.data), px.width, px.height), solid = (x, y) => x >= 0 && y >= 0 && x < px.width && y < px.height && px.data[(y * px.width + x) * 4 + 3] > 0;
    for (let y = 0; y < px.height; y++) for (let x = 0; x < px.width; x++) if (!solid(x, y) && (solid(x - 1, y) || solid(x + 1, y) || solid(x, y - 1) || solid(x, y + 1))) out.data.set([222, 222, 222, 255], (y * px.width + x) * 4);
    const to = usable(1);
    await writePixels(file(), out, { x: to.x, y: to.y, label: `${v.name}: outlined icon` });
  }

  async function draw() {
    const [r, all] = await Promise.all([get('row', at), get('icons')]);
    v = r.values;
    places = new Map();
    others = [];
    for (const [id, [x, y, w, d, s]] of Object.entries(all)) if (+id !== v.id && s === v.sheet && w > 0) {
      places.set(`${x},${y}`, [...places.get(`${x},${y}`) ?? [], +id]);
      if (x === v.iconX && y === v.iconY) others.push(+id);
    }
    const bitmap = v.sheet > 0 ? await loadPicture(file()) : null, p = picture.getContext('2d'), n = frameCount(v);
    p.clearRect(0, 0, SHEET, SHEET);
    if (bitmap) p.drawImage(bitmap, 0, 0);
    if (which.options.length !== n) which.replaceChildren(...Array.from({ length: n }, (_, i) => h('option', { value: i }, i ? `On the ground${n > 2 ? ` (${i + 1})` : ''}` : 'Icon')));
    mark();
    note.replaceChildren(!bitmap ? (v.sheet > 0 ? `${file()} doesn't exist.` : 'No icon.') : others.length ? h('span.warn', {}, `Shared with ${others.length} other ${others.length === 1 ? 'item' : 'items'}: ${others.slice(0, 4).map(i => nameOf('item', i) || i).join(', ')}${others.length > 4 ? '…' : ''}. A new picture changes them too.`) : 'Only this item uses this place.');
  }
  async function choose(e) {
    const box = sheet.getBoundingClientRect(), cell = n => Math.floor(Math.min(SHEET - 1, Math.max(0, n)) / CELL) * CELL;
    const x = cell((e.clientX - box.left) / box.width * SHEET), y = cell((e.clientY - box.top) / box.height * SHEET);
    await attempt(() => setValues(at.path, at.table, at.index, { iconX: x, iconY: y, iconW: CELL, iconH: CELL }, `${v.name}: icon`));
  }
  /** The first place no item uses and where nothing is drawn, on this sheet or the ones after it. Wide enough for all pictures */
  async function freePlace() {
    const sheets = (await get('pics')).map(p => /^picdata\/itempic_(\d+)\.dat$/i.exec(p.path)?.[1]).filter(Boolean).map(Number).sort((a, b) => a - b);
    const all = Object.values(await get('icons')), wide = CELL * frameCount(v);
    for (const s of [...sheets.filter(n => n === v.sheet), ...sheets.filter(n => n !== v.sheet)]) {
      const taken = all.filter(i => i[4] === s && i[2] > 0), px = await readPixels(`picdata/itempic_${s}.dat`);
      for (let y = 0; y + CELL <= px.height; y += CELL) for (let x = 0; x + wide <= px.width; x += wide) {
        if (s === 1 && !x && !y) continue; // kept empty by the game
        if (taken.some(([a, b, w, d]) => a < x + wide && a + w * 2 > x && b < y + CELL && b + d > y)) continue;
        let empty = true;
        for (let j = 0; j < CELL && empty; j++) for (let i = 0; i < wide; i++) if (px.data[((y + j) * px.width + x + i) * 4 + 3]) { empty = false; break; }
        if (!empty) continue;
        await setValues(at.path, at.table, at.index, { sheet: s, iconX: x, iconY: y, iconW: CELL, iconH: CELL }, `${v.name}: icon`);
        return toast(`Sheet ${s}, ${x}, ${y} is free. Replace the picture to fill it.`);
      }
    }
    throw new Error('No sheet has a free place');
  }
  const off = on('change', () => { if (sheet.isConnected) draw().catch(() => {}); });
  sheet.dispose = off;
  attempt(draw);
  return h('div.items-icon', {}, sheet, h('div.col', {}, recordForm({ ...at, only: ['Icon'] }), note,
    h('div.row', {}, which, h('button', { type: 'button', onclick: () => attempt(() => replaceRegion(usable())) }, 'Replace picture…'),
      h('button', { type: 'button', onclick: () => attempt(async () => { const r = usable(), image = await pasteImage(); if (!image) throw new Error('There is no picture on the clipboard'); await placeImage({ ...r, image }); }) }, 'Paste picture'),
      h('button', { type: 'button', onclick: () => attempt(outline), title: 'Draws the icon with a light edge into the second picture' }, 'Outline for the ground'),
      h('button', { type: 'button', onclick: () => attempt(freePlace) }, 'Use a free place')),
    h('p.muted', {}, 'Click the sheet to take another icon. Several items may use the same one. The picture to the right of the icon has a light edge: an item on the ground blinks between both.')));
}
