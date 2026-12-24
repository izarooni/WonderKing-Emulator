// All pictures of the game: browse, replace, and cut, copy, paste and move parts of them.
import { get, isDirty, linkTo, nameOf, on, picUrl, post, status } from '../core/api.js';
import { attempt, clear, confirm, debounce, dialog, h, menu, prompt, toast } from '../core/ui.js';
import { blankPixels, copyImage, decodeImage, downloadPixels, pasteImage, placeImage, readPixels, replaceRegion, toCanvas, writePixels } from '../core/image-edit.js';
import { getSprite } from '../core/sprite.js';

const GROUPS = [
  ['npc', 'NPCs and monsters', /^npcpic_/i], ['talk', 'NPC portraits', /^(npctalk|talkpic|npceventtalk)/i], ['pet', 'Pets', /^(petpic|patpic)_/i],
  ['wear', 'Equipment', /^wearitempic_/i], ['char', 'Characters', /^characterpic|charicterbrush/i], ['item', 'Items', /^itempic_/i], ['skill', 'Skill icons', /^magicpic_|^0_popup_(hunter|knight|magician|ninja|rogue|saint|scout|skillbase|warrior)/i],
  ['map', 'Map scenery', /^(mappic|sky|mine_back)/i], ['mapname', 'Map names', /^mapnamepic_/i], ['minimap', 'Minimaps and world map', /minimappic|worldmap/i],
  ['fxmob', 'Effects: monsters', /^mopeffectpic/i], ['fxwar', 'Effects: swordsman', /^swordman_/i], ['fxmage', 'Effects: magician', /^magician_/i], ['fxarch', 'Effects: archer', /^archer_/i], ['fxthief', 'Effects: thief', /^thief_/i],
  ['fxpet', 'Effects: pets', /^peteffect/i], ['fxcash', 'Effects: cash items', /^casheffect/i], ['fx', 'Effects: general', /^(effectpic|common_effect|special_effect|cloudeffect|homeani)/i],
  ['book', 'Monster book', /^MonsterBook\//i], ['help', 'Help and tutorial', /^NewHelp\/|tutorial|guide|script/i], ['game', 'Minigames', /^(pz_|omi_|card_|japan_MG|wonderbell)/i],
  ['login', 'Login and loading', /login|loading|channel|charicter/i], ['ui', 'Interface', /./],
];
const nameOfPic = p => p.slice('picdata/'.length);
const groupOf = p => GROUPS.find(g => g[2].test(nameOfPic(p)))[0];
const short = p => nameOfPic(p).replace(/\.dat$/i, '');
const FORMATS = { A8R8G8B8: 'all colours, 256 steps of transparency', A1R5G5B5: '32768 colours, transparent or not', A4R4G4B4: '4096 colours, 16 steps of transparency', R5G6B5: '65536 colours, no transparency', DXT5: 'compressed (DXT5), 256 steps of transparency', DXT1: 'compressed (DXT1), transparent or not', RUNS: 'runs, 32768 colours, transparent or not' };
const TYPES = { npc: 'NPC', item: 'item', map: 'map', pet: 'pet' };

const CSS = `
.as-split{grid-template-columns:minmax(260px,340px) minmax(0,1fr)}
.as-thumbs{display:grid;grid-template-columns:repeat(auto-fill,minmax(92px,1fr));gap:6px;padding:8px;overflow:auto;align-content:start;flex:1;min-height:0;grid-auto-rows:122px}
.as-thumb{display:flex;flex-direction:column;gap:2px;padding:4px;border:1px solid transparent;background:none;min-height:0;white-space:normal;align-items:stretch;overflow:hidden;justify-content:flex-start}
.as-thumb img{width:100%;height:84px;flex:none;object-fit:contain;border-radius:3px}
.as-thumb span{font-size:11px;overflow-wrap:anywhere;text-align:center;line-height:1.25}
.as-main{display:flex;flex-direction:column;height:100%;min-height:0}
.as-view{flex:1;min-height:160px;position:relative;overflow:hidden;outline:none;touch-action:none}
.as-view canvas{position:absolute;inset:0;cursor:crosshair}
.as-view.pan canvas{cursor:grab}.as-view.move canvas{cursor:move}
.as-pos{position:absolute;left:8px;bottom:8px;background:var(--panel);border:1px solid var(--line);border-radius:var(--r);padding:2px 8px;font-variant-numeric:tabular-nums;pointer-events:none}
.as-pos:empty{display:none}
.as-users{border-top:1px solid var(--line);background:var(--panel);padding:8px 12px;max-height:112px;overflow:auto;display:flex;flex-wrap:wrap;gap:6px;align-items:center}
.as-sel input[type=number]{width:66px}
.as-users .chip button{border:0;background:none;padding:0;min-height:20px;color:var(--accent)}
@media (max-width:800px){.as-split{grid-template-columns:minmax(0,1fr)}}`;

let internal = null; // the last copied part with its exact colours

/** The next free number in names like npcpic_12.dat */
function nextName(path, all) {
  const m = /^(.*?)(\d+)(\D*)$/.exec(nameOfPic(path));
  if (!m) return nameOfPic(path).replace(/\.dat$/i, '_2.dat');
  const taken = new Set(all.map(f => nameOfPic(f.path).toLowerCase()));
  let n = +m[2] + 1;
  while (taken.has(`${m[1]}${n}${m[3]}`.toLowerCase())) n++;
  return `${m[1]}${n}${m[3]}`;
}

async function mount(el, params) {
  if (!document.getElementById('as-css')) document.head.append(h('style', { id: 'as-css' }, CSS));
  let pics = await get('pics'), group = 'npc', path = null;

  // ---- the list
  const choose = h('select.grow', { 'aria-label': 'Group', onchange: () => { group = choose.value; drawList(); } });
  const search = h('input.grow', { type: 'search', placeholder: 'File name, or name of an NPC, item, map', 'aria-label': 'Filter', oninput: debounce(() => attempt(find), 200) });
  const thumbs = h('div.as-thumbs'), count = h('span.muted');
  let found = null; // paths found by the name of what they show
  async function find() {
    const q = search.value.trim().toLowerCase();
    found = q.length > 1 ? new Set(await get('picsearch', { q })) : null;
    drawList();
  }
  function drawGroups() {
    const n = new Map();
    for (const p of pics) n.set(groupOf(p.path), (n.get(groupOf(p.path)) ?? 0) + 1);
    clear(choose, h('option', { value: 'all' }, `Everything (${pics.length})`), h('option', { value: 'changed' }, 'Changed, not saved'), GROUPS.filter(g => n.has(g[0])).map(([id, t]) => h('option', { value: id }, `${t} (${n.get(id)})`)));
    choose.value = group;
  }
  const thumb = p => h('button.as-thumb', { dataset: { path: p.path }, class: p.path === path ? 'on' : '', title: `${nameOfPic(p.path)}, ${p.width} × ${p.height}`, 'aria-pressed': String(p.path === path), onclick: () => { location.hash = `#/assets/${nameOfPic(p.path)}`; },
    oncontextmenu: e => menu(e, fileMenu(p.path)) }, h('img.checker', { loading: 'lazy', alt: '', src: picUrl(p.path, { max: 92 }) }), h('span', {}, `${isDirty(p.path) ? '• ' : ''}${short(p.path)}`));
  function drawList() {
    const q = search.value.trim().toLowerCase();
    // a search looks everywhere, the group only sorts what is browsed
    const list = pics.filter(p => q ? nameOfPic(p.path).toLowerCase().includes(q) || found?.has(p.path) : group === 'all' || (group === 'changed' ? isDirty(p.path) : groupOf(p.path) === group));
    count.textContent = `${list.length}`;
    clear(thumbs, list.length ? list.map(thumb) : h('p.empty', {}, q ? 'Nothing found.' : 'No pictures.'));
  }
  const mark = () => { for (const t of thumbs.querySelectorAll('.as-thumb')) { const is = t.dataset.path === path; t.classList.toggle('on', is); t.setAttribute('aria-pressed', String(is)); } };

  const fileMenu = p => [
    { label: 'Replace…', run: () => replaceRegion({ path: p }) }, { label: 'Download PNG', run: async () => downloadPixels(await readPixels(p), `${short(p).replace(/\//g, '_')}.png`) }, null,
    { label: 'Duplicate…', run: () => duplicate(p) }, { label: 'Rename…', run: () => duplicate(p, 'rename') }, { label: 'Delete', danger: true, run: () => remove(p) }];
  async function duplicate(p, op = 'copy') {
    const to = await prompt(op === 'copy' ? 'Duplicate picture' : 'Rename picture', op === 'copy' ? nextName(p, pics) : nameOfPic(p), { hint: 'The game finds pictures by this name.', label: op === 'copy' ? 'Duplicate' : 'Rename' });
    if (!to || to === nameOfPic(p)) return;
    if (!/\.dat$/i.test(to)) throw new Error('The name must end with .dat');
    await post('file', { op, paths: [p], to: `picdata/${to}` });
    location.hash = `#/assets/${to}`;
  }
  async function remove(p) {
    const users = await get('picusers', { path: p });
    if (users.length && !await confirm('Delete picture?', `${short(p)} is used by ${users.length} ${users.length === 1 ? 'object' : 'objects'}, for example ${nameOf(users[0].type, users[0].id) || `${TYPES[users[0].type]} ${users[0].id}`}. They would have no picture in the game.`, 'Delete')) return;
    await post('file', { op: 'delete', paths: [p] });
    toast(`Deleted ${short(p)}. Undo brings it back.`);
    if (p === path) location.hash = '#/assets';
  }
  async function add() {
    const like = path ?? pics.find(p => groupOf(p.path) === group)?.path ?? 'picdata/npcpic_0.dat', now = pics.find(p => p.path === like);
    const name = h('input', { type: 'text', value: nextName(like, pics) });
    const sizes = ['32', '64', '128x64', '128', '256x128', '256', '512x256', '512', '1024', '2048'], cur = now ? (now.width === now.height ? `${now.width}` : `${now.width}x${now.height}`) : '512';
    const size = h('select', {}, sizes.map(s => h('option', { value: s, selected: s === cur }, s.includes('x') ? s.replace('x', ' × ') : `${s} × ${s}`)));
    const made = await dialog({ title: 'Add picture', body: h('div.col', {}, h('label.col', {}, 'File name', name), h('p.muted', {}, 'Names ending in _8b.dat hold smooth transparency, _1b.dat are the smallest. Use the size of similar pictures, the game expects it.'), h('label.col', {}, 'Size', size)),
      buttons: [{ label: 'Cancel', value: null }, { label: 'Add', primary: true, run: async () => {
        const n = name.value.trim();
        if (!/\.dat$/i.test(n)) throw new Error('The name must end with .dat');
        if (pics.some(p => p.path.toLowerCase() === `picdata/${n}`.toLowerCase())) throw new Error(`${n} already exists`);
        await post('pic', new Uint8Array(0), { path: `picdata/${n}`, size: size.value });
        return n;
      } }] });
    if (made) location.hash = `#/assets/${made}`;
  }

  const main = h('div.main');
  el.append(h('div.split.as-split', {}, h('div.side', {}, h('div.bar', {}, choose, count), h('div.bar', {}, search, h('button', { onclick: () => attempt(add) }, 'Add…')), thumbs), main));
  let editor = null;
  async function open(raw) {
    const [name, region] = raw.split('@');
    const p = name && `picdata/${name}`, hit = p && pics.find(x => x.path.toLowerCase() === p.toLowerCase());
    if (!hit) {
      editor?.dispose(); editor = null; path = null; mark();
      return void clear(main, h('p.empty', {}, p ? `${name} doesn't exist.` : 'Choose a picture. Drag over it to select a part, which you can replace, copy, cut, paste and move.'));
    }
    const jump = path === null;
    if (editor && path === hit.path) { if (region) editor.select(region); return; }
    editor?.dispose();
    path = hit.path;
    if (jump && !search.value && groupOf(path) !== group) { group = groupOf(path); choose.value = group; drawList(); }
    mark();
    if (jump) thumbs.querySelector('.on')?.scrollIntoView({ block: 'center' });
    editor = pictureEditor(hit, { fileMenu: () => fileMenu(path) });
    clear(main, editor.el);
    await editor.load(region);
  }
  drawGroups();
  if (params.length) group = groupOf(`picdata/${params.join('/')}`);
  choose.value = group;
  drawList();

  let dirty = new Set(status.dirty.map(x => x.path));
  const off = on('change', () => attempt(async () => {
    const now = new Set(status.dirty.map(x => x.path)), touched = new Set([...dirty, ...now]);
    dirty = now;
    if (![...touched].some(p => p.startsWith('picdata/'))) return;
    const next = await get('pics'), other = next.length !== pics.length || next.some((p, i) => p.path !== pics[i].path);
    pics = next;
    if (other || group === 'changed') { drawGroups(); drawList(); }
    else for (const t of thumbs.querySelectorAll('.as-thumb')) if (touched.has(t.dataset.path)) t.replaceWith(thumb(pics.find(p => p.path === t.dataset.path)));
    if (path && !pics.some(p => p.path === path)) await open(nameOfPic(path));
    else if (!path && params.length) await open(params.join('/'));
    else if (path && touched.has(path)) await editor?.reload();
  }));
  await open(params.join('/'));
  return { update(p) { params = p; return attempt(() => open(p.join('/'))); }, dispose() { off(); editor?.dispose(); } };
}

/** Large view of one picture with a selection */
function pictureEditor(pic, { fileMenu }) {
  const { path } = pic;
  let info = pic, format, px = null, image = null, users = [], parts = [], zoom = 1, ox = 0, oy = 0, sel = null, float = null, gone = false, showMagenta = false, showParts = false;
  const canvas = h('canvas'), pos = h('div.as-pos'), view = h('div.as-view.checker', { tabIndex: 0, 'aria-label': 'Picture', onkeydown: key }, canvas, pos);
  const facts = h('span.muted'), selBar = h('div.bar.as-sel'), usersBar = h('div.as-users'), zoomText = h('span.num', { style: { width: '46px' } });
  const kinds = h('select', { 'aria-label': 'Colour format', title: 'If the colours look wrong, the file has another format than its name says', onchange: () => attempt(async () => { format = kinds.value; await reload(); }) });
  const btn = (label, run, props) => h('button', { type: 'button', onclick: () => attempt(run), ...props }, label);
  const check = (text, fn) => h('label.row', { style: { gap: '5px' } }, h('input', { type: 'checkbox', onchange: e => { fn(e.target.checked); draw(); } }), text);
  const el = h('div.as-main', {},
    h('div.bar', {}, h('h3', {}, short(path)), facts, kinds, h('span.spacer'), btn('Replace…', () => replaceRegion({ path, format })), btn('Download', () => downloadPixels(px, `${short(path).replace(/\//g, '_')}.png`)),
      h('button', { type: 'button', 'aria-label': 'More', onclick: e => { const r = e.currentTarget.getBoundingClientRect(); menu(new MouseEvent('click', { clientX: r.left, clientY: r.bottom }), fileMenu()); } }, 'More')),
    selBar, view, h('div.bar', {}, btn('−', () => zoomBy(1 / 1.5), { 'aria-label': 'Zoom out' }), zoomText, btn('+', () => zoomBy(1.5), { 'aria-label': 'Zoom in' }), btn('Fit', fit), btn('1:1', () => { zoom = 1; center(); }),
      h('span.spacer'), check('Show the unused area', v => { showMagenta = v; image = makeImage(); }), check('Show parts', v => { showParts = v; })), usersBar);

  function makeImage() {
    if (!showMagenta) return toCanvas(px);
    const d = px.data.slice();
    for (let i = 0; i < d.length; i += 4) if (d[i + 3] === 0 && d[i] === 255 && d[i + 1] === 0 && d[i + 2] === 255) d[i + 3] = 255;
    return toCanvas({ ...px, data: d });
  }
  async function reload() {
    const [p, i] = await Promise.all([readPixels(path, { format }), get('picinfo', { path, format })]);
    if (gone) return;
    px = p; info = i; image = makeImage(); float = null;
    facts.textContent = `${i.width} × ${i.height}, ${FORMATS[i.format]}`;
    clear(kinds, i.formats.map(f => h('option', { value: f, selected: f === i.format }, f)));
    kinds.hidden = i.formats.length < 2;
    drawSelection(); draw();
  }
  async function load(region) {
    await reload();
    if (gone) return;
    resize(); fit();
    if (region) select(region);
    users = await get('picusers', { path });
    if (gone) return;
    parts = users.filter(u => u.w).map(u => ({ ...u }));
    drawUsers();
    // frames of animations are parts too
    const seen = new Set();
    for (const u of users.filter(x => !x.w && ['npc', 'pet', 'item'].includes(x.type)).slice(0, 12)) {
      const s = await getSprite(u.type === 'item' ? 'wear' : u.type, u.id).catch(() => null);
      for (const a of s?.actions ?? []) for (const f of a.frames) {
        if ((f.pic ?? s.pic)?.toLowerCase() !== path.toLowerCase() || f.w <= 0 || f.h <= 0) continue;
        const k = [f.x, f.y, f.w, f.h].join();
        if (!seen.has(k)) { seen.add(k); parts.push({ x: f.x, y: f.y, w: f.w, h: f.h, title: a.name }); }
      }
    }
    if (!gone) draw();
  }
  function drawUsers() {
    if (!users.length) return clear(usersBar, h('span.muted', {}, 'Nothing in the data files refers to this picture. The game may use it directly.'));
    const inside = u => !sel || !u.w || u.x < sel.x + sel.w && sel.x < u.x + u.w && u.y < sel.y + sel.h && sel.y < u.y + u.h;
    const list = users.filter(inside), shown = list.slice(0, 60);
    clear(usersBar, h('span.muted', {}, 'Used by'), shown.map(u => { const n = nameOf(u.type, u.id) || `${TYPES[u.type]} ${u.id}`, link = linkTo(u.type, u.id);
      return h('span.chip', { title: `${TYPES[u.type]} ${u.id}` }, link ? h('a', { href: link }, n) : n, u.w && h('button', { type: 'button', title: 'Select its part of the picture', onclick: () => { sel = { x: u.x, y: u.y, w: u.w, h: u.h }; clamp(); show(sel); drawSelection(); draw(); } }, 'select')); }),
      list.length > shown.length && h('span.muted', {}, `and ${list.length - shown.length} more`), !list.length && h('span.muted', {}, 'nothing in this selection'));
  }

  // ---- drawing
  let queued = false;
  function draw() { if (!queued) { queued = true; requestAnimationFrame(paint); } }
  function paint() {
    queued = false;
    if (gone || !image) return;
    const c = canvas.getContext('2d');
    c.setTransform(1, 0, 0, 1, 0, 0);
    c.clearRect(0, 0, canvas.width, canvas.height);
    c.imageSmoothingEnabled = zoom < 1;
    c.drawImage(image, ox, oy, px.width * zoom, px.height * zoom);
    c.strokeStyle = 'rgb(128 128 128)'; c.lineWidth = 1;
    c.strokeRect(Math.round(ox) - .5, Math.round(oy) - .5, Math.round(px.width * zoom) + 1, Math.round(px.height * zoom) + 1);
    if (float) {
      if (float.from) { c.fillStyle = 'rgb(128 128 128 / .6)'; c.fillRect(ox + float.from.x * zoom, oy + float.from.y * zoom, float.from.w * zoom, float.from.h * zoom); }
      c.drawImage(float.canvas, ox + sel.x * zoom, oy + sel.y * zoom, sel.w * zoom, sel.h * zoom);
    }
    if (showParts) { c.strokeStyle = '#1fa2ff'; for (const r of parts) c.strokeRect(Math.round(ox + r.x * zoom) + .5, Math.round(oy + r.y * zoom) + .5, r.w * zoom, r.h * zoom); }
    if (sel) {
      const r = [Math.round(ox + sel.x * zoom) - .5, Math.round(oy + sel.y * zoom) - .5, Math.round(sel.w * zoom) + 1, Math.round(sel.h * zoom) + 1];
      c.strokeStyle = '#000'; c.setLineDash([]); c.strokeRect(...r);
      c.strokeStyle = '#fff'; c.setLineDash([5, 4]); c.strokeRect(...r); c.setLineDash([]);
    }
    zoomText.textContent = `${Math.round(zoom * 100)}%`;
  }
  function resize() { canvas.width = view.clientWidth; canvas.height = view.clientHeight; draw(); }
  function center() { ox = Math.round((canvas.width - px.width * zoom) / 2); oy = Math.round((canvas.height - px.height * zoom) / 2); draw(); }
  function fit() { zoom = Math.min((canvas.width - 24) / px.width, (canvas.height - 24) / px.height); zoom = zoom > 1 ? Math.min(8, Math.floor(zoom)) : Math.max(.05, zoom); center(); }
  function zoomBy(k, x = canvas.width / 2, y = canvas.height / 2) {
    let next = Math.max(.1, Math.min(32, zoom * k));
    if (next > 1) next = k > 1 ? Math.ceil(next) : Math.floor(next);
    next = Math.max(next, .1);
    if (zoom < 1 && next > 1 || zoom > 1 && next < 1) next = 1;
    ox = x - (x - ox) * next / zoom; oy = y - (y - oy) * next / zoom; zoom = next; draw();
  }
  function show(r) {
    if (ox + r.x * zoom < 0 || oy + r.y * zoom < 0 || ox + (r.x + r.w) * zoom > canvas.width || oy + (r.y + r.h) * zoom > canvas.height) { ox = canvas.width / 2 - (r.x + r.w / 2) * zoom; oy = canvas.height / 2 - (r.y + r.h / 2) * zoom; }
  }

  // ---- selection
  function clamp() {
    if (!sel) return;
    sel.w = Math.max(1, Math.min(px.width, sel.w)); sel.h = Math.max(1, Math.min(px.height, sel.h));
    sel.x = Math.max(0, Math.min(px.width - sel.w, sel.x)); sel.y = Math.max(0, Math.min(px.height - sel.h, sel.y));
  }
  function select(text) {
    const [x, y, w, ht] = text.split(',').map(Number);
    if (![x, y, w, ht].every(Number.isInteger)) return;
    float = null; sel = { x, y, w, h: ht }; clamp(); show(sel); drawSelection(); draw();
  }
  function drawSelection() {
    const num = (k, label) => h('label.row', { style: { gap: '4px' } }, label, h('input', { type: 'number', min: 0, value: sel[k], disabled: !!float && (k === 'w' || k === 'h'), onchange: e => { sel[k] = Math.round(+e.target.value) || 0; clamp(); drawSelection(); draw(); } }));
    if (!sel) clear(selBar, h('span.muted', {}, 'Drag to select a part, click a sprite to select it. Wheel zooms, the middle button or Space moves the view.'), h('span.spacer'), btn('Select all', all), btn('Paste', () => paste()));
    else if (float) {
      const under = h('input', { type: 'checkbox', checked: !!float.over, onchange: e => { float.over = e.target.checked; } });
      clear(selBar, num('x', 'X'), num('y', 'Y'), h('span.muted', {}, `${sel.w} × ${sel.h}`), h('label.row', { style: { gap: '5px' } }, under, 'Keep what is below transparent parts'), h('span.spacer'), btn('Cancel', drop), h('button.primary', { type: 'button', onclick: () => attempt(place) }, 'Place here'));
    } else clear(selBar, num('x', 'X'), num('y', 'Y'), num('w', 'W'), num('h', 'H'), h('span.spacer'), btn('Copy', () => copy()), btn('Cut', () => copy(true)), btn('Paste', () => paste()), btn('Move', lift), btn('Clear', erase), btn('Replace…', () => replaceRegion({ path, ...sel, format })), btn('Download', () => downloadPixels(cropped(), `${short(path).replace(/\//g, '_')}_${sel.x}_${sel.y}.png`)));
    if (users.some(u => u.w)) drawUsers();
  }
  const all = () => { sel = { x: 0, y: 0, w: px.width, h: px.height }; drawSelection(); draw(); };
  const cropped = (r = sel) => {
    const out = blankPixels(r.w, r.h);
    for (let y = 0; y < r.h; y++) { const at = ((r.y + y) * px.width + r.x) * 4; out.data.set(px.data.subarray(at, at + r.w * 4), y * r.w * 4); }
    return out;
  };
  async function copy(cut) {
    if (!sel || float) return;
    internal = cropped();
    const failed = await copyImage(internal).then(() => null, e => e);
    if (cut) await writePixels(path, blankPixels(sel.w, sel.h), { x: sel.x, y: sel.y, format, label: `Cut from ${short(path)}` });
    toast(`${cut ? 'Cut' : 'Copied'} ${internal.width} × ${internal.height} pixels${failed ? '. Other programs can\'t paste them, the browser refused.' : ''}`);
  }
  /** from: canvas of the system clipboard or a dropped file; without one it is asked for */
  async function paste(from) {
    let p = null;
    if (from === undefined) from = await pasteImage().catch(e => { if (!internal) throw e; return null; });
    if (from) {
      const data = from.getContext('2d').getImageData(0, 0, from.width, from.height).data;
      const mine = internal && internal.width === from.width && internal.height === from.height && internal.data.every((v, i) => internal.data[i | 3] < 250 || Math.abs(v - data[i]) < 3);
      p = mine ? internal : { data, width: from.width, height: from.height };
    } else p = internal;
    if (!p) throw new Error('There is no picture on the clipboard');
    if (p.width > px.width || p.height > px.height) return void await placeImage({ path, ...(sel ?? {}), format, image: toCanvas(p) });
    const at = sel ?? { x: Math.round((canvas.width / 2 - ox) / zoom - p.width / 2), y: Math.round((canvas.height / 2 - oy) / zoom - p.height / 2) };
    float = { px: p, canvas: toCanvas(p) };
    sel = { x: at.x, y: at.y, w: p.width, h: p.height };
    clamp(); drawSelection(); draw(); view.focus();
  }
  function lift() {
    if (!sel || float) return;
    const p = cropped();
    float = { px: p, canvas: toCanvas(p), from: { ...sel } };
    drawSelection(); draw(); view.focus();
  }
  function drop() { if (float?.from) sel = float.from; float = null; drawSelection(); draw(); }
  async function place() {
    const f = float, r = f.from, moved = !r || r.x !== sel.x || r.y !== sel.y;
    if (!moved) return drop();
    const u = r ? { x: Math.min(r.x, sel.x), y: Math.min(r.y, sel.y) } : { x: sel.x, y: sel.y };
    u.w = (r ? Math.max(r.x + r.w, sel.x + sel.w) : sel.x + sel.w) - u.x; u.h = (r ? Math.max(r.y + r.h, sel.y + sel.h) : sel.y + sel.h) - u.y;
    const out = cropped(u);
    if (r) for (let y = 0; y < r.h; y++) out.data.fill(0, ((r.y - u.y + y) * u.w + r.x - u.x) * 4, ((r.y - u.y + y) * u.w + r.x - u.x + r.w) * 4);
    for (let y = 0; y < sel.h; y++) for (let x = 0; x < sel.w; x++) {
      const i = (y * sel.w + x) * 4, o = ((sel.y - u.y + y) * u.w + sel.x - u.x + x) * 4;
      if (!f.over || f.px.data[i + 3] > 127) out.data.set(f.px.data.subarray(i, i + 4), o);
    }
    const w = await writePixels(path, out, { x: u.x, y: u.y, format, label: `${r ? 'Move a part of' : 'Paste into'} ${short(path)}` });
    if (!w.changed) { drop(); toast('The picture already looks like this'); }
  }
  async function erase() { if (sel) await writePixels(path, blankPixels(sel.w, sel.h), { x: sel.x, y: sel.y, format, label: `Clear a part of ${short(path)}` }); }

  // ---- mouse and keyboard
  const at = e => { const r = canvas.getBoundingClientRect(); return { sx: e.clientX - r.left, sy: e.clientY - r.top, x: Math.floor((e.clientX - r.left - ox) / zoom), y: Math.floor((e.clientY - r.top - oy) / zoom) }; };
  const within = (p, r) => r && p.x >= r.x && p.y >= r.y && p.x < r.x + r.w && p.y < r.y + r.h;
  let drag = null, space = false;
  canvas.addEventListener('pointerdown', e => {
    if (!px || e.button === 2) return;
    view.focus({ preventScroll: true });
    canvas.setPointerCapture(e.pointerId);
    const p = at(e);
    if (e.button === 1 || space) { e.preventDefault(); drag = { pan: true, sx: p.sx - ox, sy: p.sy - oy }; }
    else if (float && within(p, sel)) drag = { move: true, dx: p.x - sel.x, dy: p.y - sel.y };
    else if (!float) drag = { x: p.x, y: p.y, start: p };
  });
  canvas.addEventListener('pointermove', e => {
    if (!px) return;
    const p = at(e), i = (p.y * px.width + p.x) * 4;
    pos.textContent = p.x >= 0 && p.y >= 0 && p.x < px.width && p.y < px.height ? `${p.x}, ${p.y}   ${px.data[i + 3] ? `#${[0, 1, 2].map(k => px.data[i + k].toString(16).padStart(2, '0')).join('')}${px.data[i + 3] < 255 ? `, ${Math.round(px.data[i + 3] / 2.55)}%` : ''}` : 'transparent'}` : `${px.width} × ${px.height}`;
    view.classList.toggle('move', !!float && within(p, sel)); view.classList.toggle('pan', space);
    if (!drag) return;
    if (drag.pan) { ox = p.sx - drag.sx; oy = p.sy - drag.sy; }
    else if (drag.move) { sel.x = p.x - drag.dx; sel.y = p.y - drag.dy; clamp(); drawSelection(); }
    else {
      if (!drag.on && Math.hypot(p.sx - drag.start.sx, p.sy - drag.start.sy) < 4) return;
      drag.on = true;
      const c = (v, max) => Math.max(0, Math.min(max - 1, v)), x0 = c(drag.x, px.width), y0 = c(drag.y, px.height), x1 = c(p.x, px.width), y1 = c(p.y, px.height);
      sel = { x: Math.min(x0, x1), y: Math.min(y0, y1), w: Math.abs(x1 - x0) + 1, h: Math.abs(y1 - y0) + 1 };
      drawSelection();
    }
    draw();
  });
  canvas.addEventListener('pointerup', () => {
    if (drag && !drag.pan && !drag.move && !drag.on) { // a click takes the smallest part below it
      const hit = parts.filter(r => within(drag.start, r)).sort((a, b) => a.w * a.h - b.w * b.h)[0];
      sel = hit ? { x: hit.x, y: hit.y, w: hit.w, h: hit.h } : null;
      clamp(); drawSelection(); draw();
    }
    drag = null;
  });
  canvas.addEventListener('wheel', e => { e.preventDefault(); if (!px) return; const p = at(e); zoomBy(e.deltaY < 0 ? 1.25 : 1 / 1.25, p.sx, p.sy); }, { passive: false });
  view.addEventListener('keyup', e => { if (e.key === ' ') space = false; });
  view.addEventListener('blur', () => { space = false; });
  view.addEventListener('dragover', e => e.preventDefault());
  view.addEventListener('drop', e => { e.preventDefault(); const f = e.dataTransfer.files[0]; if (f) attempt(async () => { const c = await decodeImage(f); if (c.width === px.width && c.height === px.height) await placeImage({ path, format, image: c }); else await paste(c); }); });
  function key(e) {
    const k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey, run = fn => { e.preventDefault(); e.stopPropagation(); attempt(fn); };
    if (ctrl && k === 'c') run(() => copy());
    else if (ctrl && k === 'x') run(() => copy(true));
    else if (ctrl && k === 'a') run(all);
    else if (k === ' ') { e.preventDefault(); space = true; }
    else if (k === 'escape') run(() => { if (float) drop(); else { sel = null; drawSelection(); draw(); } });
    else if (k === 'enter' && float) run(place);
    else if (k === 'delete' && sel && !float) run(erase);
    else if (k.startsWith('arrow') && sel) run(() => { const n = e.shiftKey ? 10 : 1; sel.x += k === 'arrowleft' ? -n : k === 'arrowright' ? n : 0; sel.y += k === 'arrowup' ? -n : k === 'arrowdown' ? n : 0; clamp(); drawSelection(); draw(); });
    else if (k === '+' || k === '=') run(() => zoomBy(1.5)); else if (k === '-') run(() => zoomBy(1 / 1.5)); else if (k === '0') run(fit);
  }
  // the paste event gives the image without asking the user for permission
  const onpaste = e => { if (!view.contains(document.activeElement)) return; e.preventDefault(); const f = [...e.clipboardData.files].find(x => x.type.startsWith('image/')); attempt(async () => paste(f ? await decodeImage(f) : null)); };
  document.addEventListener('paste', onpaste);
  const size = new ResizeObserver(() => { if (px) resize(); });
  size.observe(view);
  return { el, load, reload, select, dispose() { gone = true; size.disconnect(); document.removeEventListener('paste', onpaste); } };
}

export default { id: 'assets', title: 'Pictures', order: 210, mount };
