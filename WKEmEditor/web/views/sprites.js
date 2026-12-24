// Animations of NPCs, pets, equipment and the character: playing, frames, timing and the pictures behind them.
import { edit, get, nameOf, on, setValues } from '../core/api.js';
import { attempt, chooseFiles, clear, confirm, dialog, h, menu, toast } from '../core/ui.js';
import { drawFrame, getSprite, loadPicture, loadSprite, spriteThumb } from '../core/sprite.js';
import { pick } from '../core/picker.js';
import { blankPixels, copyImage, decodeImage, pasteImage, placeImage, readPixels, replaceRegion, writePixels } from '../core/image-edit.js';

const TYPES = [['npc', 'NPCs'], ['pet', 'Pets'], ['wear', 'Equipment'], ['character', 'Character']];
const TICK = 1000 / 60;
// Highest picture number and the size the client expects [00421710, 0043F2C0]. Equipment can have other sizes
const PICTURES = { npc: [99999, 512], pet: [99, 512], character: [9, 512], wear: [3499, 1024] };
let frameClip = null, recordClip = null; // { type, rows } and { type, size, raw, name }

const css = `
.spr-stage { display: grid; grid-template-columns: minmax(300px, 1fr) minmax(230px, 290px); gap: 12px; }
.spr-canvas { width: 100%; height: 320px; border-radius: 6px; touch-action: none; cursor: grab; display: block; }
.spr-strip { display: flex; gap: 6px; overflow: auto hidden; padding: 4px; min-height: 116px; }
.spr-strip > button { flex: none; width: 76px; height: 106px; padding: 3px; display: grid; gap: 0; grid-template-rows: 60px 16px 16px; line-height: 16px; justify-items: center; align-content: space-between; font-size: 11px; }
.spr-strip > button.sel { background: var(--accent-bg); border-color: var(--accent); }
.spr-strip > button.cur { box-shadow: inset 0 -3px var(--accent); }
.spr-strip > button.drop { border-left: 3px solid var(--accent); }
.spr-sheet { overflow: auto; max-height: 560px; border: 1px solid var(--line); border-radius: 6px; }
.spr-sheet canvas { display: block; touch-action: none; cursor: crosshair; }
.spr-nums { display: grid; grid-template-columns: 1fr 1fr; gap: 6px 10px; align-content: start; }
.spr-nums label:not(.row) { display: grid; font-size: 12px; color: var(--muted); }
.spr-list { overflow: auto; flex: 1; min-height: 0; position: relative; }
.spr-list > div > button { position: absolute; left: 4px; right: 4px; height: 38px; border: 0; background: none; justify-content: flex-start; overflow: hidden; }
.spr-list > div > button.on { background: var(--accent-bg); }
@media (max-width: 1100px) { .spr-stage { grid-template-columns: minmax(0, 1fr); } }`;

/** List that draws only the visible rows. Items: { id, name, has } */
function objectList(onopen) {
  const H = 38;
  let type = 'npc', all = [], shown = [], current = null;
  const inner = h('div', { style: { position: 'relative' } }), count = h('span.muted');
  const search = h('input.grow', { type: 'search', placeholder: 'Name or id', 'aria-label': 'Filter', oninput: () => { filter(); box.scrollTop = 0; } });
  const box = h('div.spr-list', { tabIndex: 0, onscroll: () => draw(), onkeydown: e => {
    if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
    e.preventDefault();
    const n = shown[Math.max(0, Math.min(shown.length - 1, shown.findIndex(x => x.id === current) + (e.key === 'ArrowDown' ? 1 : -1)))];
    if (n) onopen(n.id);
  } }, inner);
  function filter() {
    const q = search.value.trim().toLowerCase();
    shown = all.filter(x => !q || String(x.id) === q || x.name.toLowerCase().includes(q));
    count.textContent = String(shown.length);
    inner.style.height = `${shown.length * H}px`;
    draw();
  }
  function draw() {
    for (const c of inner.querySelectorAll('canvas')) c.dispose?.();
    const from = Math.max(0, Math.floor(box.scrollTop / H) - 3);
    clear(inner, shown.length ? shown.slice(from, from + Math.ceil((box.clientHeight || 700) / H) + 8).map((x, i) => h('button', {
      type: 'button', tabIndex: -1, class: x.id === current ? 'on' : '', style: { top: `${(from + i) * H}px` }, onclick: () => { box.focus({ preventScroll: true }); onopen(x.id); },
    }, x.has ? spriteThumb(type, x.id, 32) : h('span', { style: { width: '32px' } }), h('span.muted.num', { style: { width: '36px' } }, String(x.id)), x.name || h('span.muted', {}, 'no name'), !x.has && h('span.muted', {}, '(empty)'))) : h('p.empty', {}, 'Nothing matches the filter.'));
  }
  const size = new ResizeObserver(draw);
  size.observe(box);
  return {
    head: h('div.bar', {}, search, count), box,
    async load(t) { if (t !== type) { search.value = ''; box.scrollTop = 0; } type = t; all = await get('sprites', { type }); filter(); return all; },
    select(id) {
      current = id;
      const at = shown.findIndex(x => x.id === id);
      if (at >= 0 && (at * H < box.scrollTop || (at + 1) * H > box.scrollTop + box.clientHeight)) box.scrollTop = Math.max(0, at * H - box.clientHeight / 2);
      draw();
    },
    dispose() { size.disconnect(); },
  };
}

function mount(el, params) {
  let type = 'npc', id = 0, sources = [], source = null, values = null, fields = [], action = null, sel = new Set(), cur = 0, playing = true;
  let speed = 1, zoom = 2, sheetZoom = 1, flip = false, onion = false, showBody = true, body = null, layers = [], since = 0, raf = 0, dead = false, stageDrag = null, sheetDrag = null, turn = 0;

  const go = (t, i) => { location.hash = `#/sprites/${t}/${i}`; };
  const list = objectList(i => go(type, i));
  const tabs = h('div.tabs', {}, TYPES.map(([t, title]) => h('button', { type: 'button', dataset: { t }, onclick: () => attempt(async () => go(t, (await list.load(t)).find(x => x.has)?.id ?? 1)) }, title)));
  const main = h('div.main');
  el.append(h('style', {}, css), h('div.split', {}, h('div.side', {}, tabs, list.head, list.box), main));

  // ---- data
  const src = () => sources[source];
  const rows = () => values?.[`action${action}`] ?? [];
  const actionField = a => fields.find(f => f.name === `action${a}`);
  const actionTitle = a => (actionField(a)?.label ?? `Action ${a}`).replace(/ \(\d+\)$/, '');
  const picOf = r => r.pic ? `${src().pics}${r.pic}.dat` : null;
  /** A row of the record as a frame for drawing: the file has the centre, drawing needs the corner */
  const frame = r => ({ x: r.x, y: r.y, w: r.w, h: r.h, ox: r.ox - Math.trunc(r.w / 2), oy: r.oy - Math.trunc(r.h / 2), pic: picOf(r) });
  const timed = () => fields.some(f => f.columns?.some(c => c.name === 'delay'));
  const ticks = i => rows()[i]?.delay ?? body?.actions.find(a => a.index === action)?.frames[i]?.ticks ?? 10;
  const used = () => fields.filter(f => /^action\d+$/.test(f.name) && values[f.name].length).map(f => +f.name.slice(6));
  const title = () => nameOf(type === 'wear' ? 'item' : type, id) || (type === 'character' ? 'Character' : `${type === 'npc' ? 'NPC' : 'Pet'} ${id}`);
  /** Changes the size and position of the rectangle while the visible pixels stay where they are, or (keep) the corner stays */
  function withRect(r, next, pixelsStay) {
    const f = frame(r), left = f.ox + (pixelsStay ? next.x - r.x : 0), top = f.oy + (pixelsStay ? next.y - r.y : 0);
    const out = { ...r, ...next, ox: left + Math.trunc(next.w / 2), oy: top + Math.trunc(next.h / 2) };
    if ('halfW' in r) { out.halfW = Math.trunc(next.w / 2); out.halfH = Math.trunc(next.h / 2); }
    return out;
  }
  const save = (next, what) => attempt(async () => {
    try { await setValues(src().path, src().table, src().index, { [`action${action}`]: next }, `${title()}, ${actionTitle(action)}: ${what}`); }
    catch (e) { await load(); throw e; }
  });
  const change = (what, fn) => {
    let next;
    try { next = rows().map((r, i) => sel.has(i) ? fn(r, i) : r); } catch (e) { drawNums(); return attempt(() => { throw e; }); }
    return save(next, what);
  };

  async function load() {
    const mine = ++turn;
    const found = await get('spritesources', { type, id });
    if (mine !== turn || dead) return;
    sources = found;
    const all = type === 'wear' ? await Promise.all(sources.map((s, i) => getSprite('wear', id, i).catch(() => null))) : [];
    if (mine !== turn || dead) return;
    layers = all;
    layers.forEach(s => s && loadSprite(s));
    if (source === null) { // items can use another layer for each action, bows for example
      const shows = s => (s?.actions.find(a => a.index === (action ?? 31)) ?? s?.actions[0])?.frames.some(f => f.w > 0);
      source = Math.max(0, layers.findIndex(shows));
    }
    source = Math.min(source, Math.max(0, sources.length - 1));
    if (!sources.length) { values = null; return draw(); }
    const [r, b] = await Promise.all([get('row', { path: src().path, table: src().table, index: src().index }), type === 'wear' ? getSprite('character', 1) : null]);
    if (mine !== turn || dead) return;
    values = r.values; fields = r.fields; body = b;
    if (body) loadSprite(body);
    const have = used();
    if (action === null || !have.includes(action)) { action = (type === 'npc' ? [4, 31] : [31, 4]).find(a => have.includes(a)) ?? have[0] ?? null; sel = new Set([0]); cur = 0; }
    const n = rows().length;
    sel = new Set([...sel].filter(i => i < n));
    if (!sel.size && n) sel.add(0);
    cur = Math.min(cur, Math.max(0, n - 1));
    await Promise.all([...new Set(rows().map(picOf))].map(p => loadPicture(p)));
    if (mine === turn && !dead) draw();
  }

  // ---- page
  let stage, sheet, strip, nums, sheetBox;
  function draw() {
    for (const c of main.querySelectorAll('canvas')) c.dispose?.();
    stage = sheet = strip = null;
    if (!values) return void clear(main, h('p.empty', {}, 'There is no animation with this id.'));
    const focused = [...main.querySelectorAll('.spr-nums input, .spr-strip')].indexOf(document.activeElement);
    const have = used(), scroll = main.scrollTop, sheetAt = sheetBox && [sheetBox.scrollLeft, sheetBox.scrollTop];
    const head = h('div.bar', {}, h('h2', {}, title()), h('span.muted', {}, `id ${id}`),
      sources.length > 1 && h('select', { 'aria-label': 'Part', onchange: e => { source = +e.target.value; action = null; load(); } }, sources.map((s, i) => h('option', { value: i, selected: i === source }, s.label))), h('span.spacer'),
      h('button', { onclick: () => { recordClip = { type, size: values.raw.length, raw: values.raw, name: title() }; toast(`Copied all actions of ${title()}`); } }, 'Copy animation'),
      h('button', { disabled: !recordClip, title: recordClip ? `From ${recordClip.name}` : '', onclick: () => attempt(() => replaceAll(recordClip)) }, 'Paste animation'),
      type === 'npc' && h('button', { onclick: () => attempt(copyFrom) }, 'Copy from another NPC…'),
      have.length > 0 && type === 'npc' && h('button.danger', { onclick: () => attempt(async () => {
        if (await confirm('Remove this animation?', `${title()} will be invisible in the game.`, 'Remove')) await setValues(src().path, src().table, src().index, { raw: '00'.repeat(values.raw.length / 2) }, `Remove the animation of ${title()}`);
      }) }, 'Remove'));
    if (!have.length) {
      return void clear(main, head, h('div.empty.col', {}, h('p', {}, `${title()} has no frames yet. Copy the animation of something similar, or start with an empty action.`), h('div.row', {}, addActionButton(have))));
    }
    const actions = h('div.row.pad', { style: { paddingBottom: 0 }, role: 'group', 'aria-label': 'Actions' }, have.map(a => h('button', {
      class: a === action ? 'on' : '', 'aria-pressed': String(a === action), title: `Action ${a}`, onclick: () => { action = a; sel = new Set([0]); cur = 0; playing = true; load(); }, oncontextmenu: e => actionMenu(e, a),
    }, actionTitle(a), h('span.muted', {}, String(values[`action${a}`].length)))), addActionButton(have));

    stage = h('canvas.spr-canvas.checker.pixel', { 'aria-label': 'Preview. Drag to move the selected frames', onpointerdown: stageDown, onpointermove: stageMove, onpointerup: stageUp, onpointercancel: () => { stageDrag = null; } });
    strip = h('div.spr-strip', { tabIndex: 0, role: 'listbox', 'aria-label': 'Frames', 'aria-multiselectable': 'true', onkeydown: stripKey });
    nums = h('div.spr-nums');
    sheet = h('canvas.pixel.checker', { 'aria-label': 'Picture with the rectangles of the frames', onpointerdown: sheetDown, onpointermove: sheetMove, onpointerup: sheetUp, onpointercancel: () => { sheetDrag = null; drawSheet(); } });
    sheetBox = h('div.spr-sheet', {}, sheet);
    const check = (label, on, set) => h('label.row', { style: { gap: '4px' } }, h('input', { type: 'checkbox', checked: on, onchange: e => set(e.target.checked) }), label);
    const play = h('button', { onclick: () => { playing = !playing; play.textContent = playing ? 'Pause' : 'Play'; } }, playing ? 'Pause' : 'Play');
    clear(main, head, actions, h('div.pad.col', { style: { gap: '14px' } },
      h('div.spr-stage', {}, h('div.col', {}, stage, h('div.row', {}, play,
        h('label.row', {}, 'Speed', h('select', { onchange: e => { speed = +e.target.value; } }, [0.1, 0.25, 0.5, 1, 2].map(v => h('option', { value: v, selected: v === speed }, `${v * 100}%`)))),
        h('label.row', {}, 'Zoom', h('select', { onchange: e => { zoom = +e.target.value; } }, [0.5, 1, 2, 3, 4, 6].map(v => h('option', { value: v, selected: v === zoom }, `${v * 100}%`)))),
        check('Mirror', flip, v => { flip = v; }), check('Neighbouring frames', onion, v => { onion = v; }), type === 'wear' && check('Body and other layers', showBody, v => { showBody = v; }))), nums),
      h('div.col', {}, h('div.row', {}, h('h3', {}, 'Frames'), h('span.muted', {}, `${rows().length} of at most ${actionField(action).max}`), h('span.spacer'),
        h('button', { onclick: () => attempt(addFrame) }, 'Add'), h('button', { onclick: () => attempt(duplicate) }, 'Duplicate'), h('button', { onclick: () => attempt(() => copy(true)) }, 'Cut'), h('button', { onclick: () => attempt(() => copy(false)) }, 'Copy'),
        h('button', { onclick: () => attempt(paste) }, 'Paste'), h('button', { onclick: () => shift(-1) }, '← Move'), h('button', { onclick: () => shift(1) }, 'Move →'), h('button.danger', { onclick: () => attempt(remove) }, 'Delete')), strip),
      h('div.col', {}, h('div.row', {}, h('h3', {}, 'Picture'), h('span.mono', {}, picOf(rows()[cur] ?? {}) ?? 'none'), h('label.row', {}, 'Zoom', h('select', { onchange: e => { sheetZoom = +e.target.value; drawSheet(); } }, [0.5, 1, 2, 3].map(v => h('option', { value: v, selected: v === sheetZoom }, `${v * 100}%`)))), h('span.spacer'),
        h('button.primary', { onclick: () => attempt(replaceFrame) }, 'Replace frame picture…'), h('button', { onclick: () => attempt(() => { needPicture(); return replaceRegion({ path: picOf(rows()[cur]) }); }) }, 'Replace whole picture…'), h('button', { onclick: () => attempt(choosePicture) }, 'Use another picture…')),
        h('p.muted', {}, 'Drag a rectangle to move it and its edges to resize it. The arrow keys move the frame by one pixel, with Shift by ten.'), sheetBox)));
    main.scrollTop = scroll;
    drawStrip(); drawNums(); drawSheet();
    if (sheetAt) [sheetBox.scrollLeft, sheetBox.scrollTop] = sheetAt;
    if (focused >= 0) main.querySelectorAll('.spr-nums input, .spr-strip')[focused]?.focus({ preventScroll: true });
  }

  function addActionButton(have) {
    const free = fields.filter(f => /^action\d+$/.test(f.name) && !have.includes(+f.name.slice(6)));
    // cells of longer actions reach into the next numbers, those can't be used
    const taken = new Set(have.flatMap(a => Array.from({ length: Math.ceil(values[`action${a}`].length / 10) - 1 }, (_, i) => a + i + 1)));
    return h('button.quiet', { onclick: () => attempt(async () => {
      const s = h('select', {}, free.map(f => +f.name.slice(6)).filter(a => !taken.has(a)).map(a => h('option', { value: a, selected: a === (type === 'npc' ? 31 : 4) }, actionField(a).label)));
      const a = await dialog({ title: 'Add action', body: h('label.row', {}, 'Action', s), buttons: [{ label: 'Cancel', value: null }, { label: 'Add', primary: true, run: () => +s.value }] });
      if (a === null) return;
      const template = rows()[0] ?? blankRow(a);
      const v = { [`action${a}`]: [{ ...template }] };
      if (!have.length) Object.assign(v, type === 'wear' ? {} : { kind: type === 'npc' ? 6 : 2, id });
      action = a; sel = new Set([0]); cur = 0;
      await setValues(src().path, src().table, src().index, v, `${title()}: add ${actionTitle(a)}`);
    }) }, 'Add action…');
  }
  const blankRow = a => Object.fromEntries(actionField(a).columns.map(c => [c.name, { w: 64, h: 64, halfW: 32, halfH: 32, oy: -28, delay: 10, pic: 1 }[c.name] ?? 0]));
  function actionMenu(e, a) {
    const all = values[`action${a}`];
    menu(e, [
      { label: 'Copy all frames', run: () => { frameClip = { type, rows: all }; toast(`Copied ${all.length} frames`); } },
      { label: 'Replace with copied frames', disabled: frameClip?.type !== type, run: () => { action = a; return save(frameClip.rows, 'replace all frames'); } }, null,
      { label: 'Delete action', danger: true, run: () => setValues(src().path, src().table, src().index, { [`action${a}`]: [] }, `${title()}: delete ${actionTitle(a)}`) },
    ]);
  }
  async function replaceAll(c) {
    if (c.type !== type || c.size !== values.raw.length) throw new Error(`The copied animation is from ${c.name} and has another format`);
    await setValues(src().path, src().table, src().index, { raw: c.raw, ...Object.fromEntries(['id', 'item', 'unk2', 'equipType'].filter(k => k in values).map(k => [k, k === 'id' && type === 'npc' ? id : values[k]])) }, `Copy the animation of ${c.name} to ${title()}`);
    toast(`${title()} now looks like ${c.name}`);
  }
  async function copyFrom() {
    const other = await pick('npc', id);
    if (!other || other === id) return;
    const r = await get('row', { path: src().path, table: src().table, index: other });
    if (!r.values.kind) throw new Error(`${nameOf('npc', other)} has no animation`);
    await replaceAll({ type, size: r.values.raw.length, raw: r.values.raw, name: nameOf('npc', other) || `NPC ${other}` });
  }

  // ---- frames
  function drawStrip() {
    const at = strip.scrollLeft;
    clear(strip, rows().map((r, i) => {
      const c = h('canvas.checker.pixel', { width: 68, height: 60 }), f = frame(r), s = Math.min(2, 66 / Math.max(1, f.w), 58 / Math.max(1, f.h));
      loadPicture(f.pic).then(b => b && drawFrame(c.getContext('2d'), b, { ...f, ox: 0, oy: 0 }, (68 - f.w * s) / 2, (60 - f.h * s) / 2, { scale: s }));
      return h('button', { type: 'button', tabIndex: -1, draggable: true, role: 'option', 'aria-selected': String(sel.has(i)), class: sel.has(i) ? 'sel' : '', title: `${r.w} × ${r.h}`,
        onclick: e => { strip.focus({ preventScroll: true }); select(i, e); }, oncontextmenu: e => { if (!sel.has(i)) select(i, {}); frameMenu(e); },
        ondragstart: e => { if (!sel.has(i)) select(i, {}, false); e.dataTransfer.setData('text/x-wkem-frame', '1'); e.dataTransfer.effectAllowed = 'move'; },
        ondragover: e => { if (e.dataTransfer.types.includes('text/x-wkem-frame')) { e.preventDefault(); e.currentTarget.classList.add('drop'); } },
        ondragleave: e => e.currentTarget.classList.remove('drop'), ondrop: e => { e.preventDefault(); moveTo(i); },
      }, c, h('span', {}, `${i + 1}`), h('span.muted', {}, timed() ? `${Math.round(ticks(i) * TICK)} ms` : ' '));
    }));
    strip.scrollLeft = at;
    markFrame();
  }
  function markFrame() { [...strip?.children ?? []].forEach((b, i) => b.classList.toggle('cur', i === cur)); }
  function select(i, e = {}) {
    if (e.shiftKey) { const a = cur; sel = new Set(); for (let n = Math.min(a, i); n <= Math.max(a, i); n++) sel.add(n); }
    else if (e.ctrlKey || e.metaKey) { sel.has(i) && sel.size > 1 ? sel.delete(i) : sel.add(i); }
    else sel = new Set([i]);
    cur = i;
    playing = false;
    const p = main.querySelector('.spr-stage button');
    if (p) p.textContent = 'Play';
    [...strip.children].forEach((b, n) => { b.classList.toggle('sel', sel.has(n)); b.setAttribute('aria-selected', String(sel.has(n))); });
    markFrame(); drawNums(); drawSheet(true);
  }
  const picked = () => [...sel].sort((a, b) => a - b);
  const limit = n => { const max = actionField(action).max; if (rows().length + n > max) throw new Error(`${actionTitle(action)} can have at most ${max} frames`); };
  async function insert(list, at, what) {
    limit(list.length);
    const next = rows().toSpliced(at, 0, ...list.map(r => ({ ...r })));
    sel = new Set(list.map((_, i) => at + i)); cur = at;
    await save(next, what);
  }
  const addFrame = () => insert([rows()[cur] ?? blankRow(action)], cur + 1, 'add frame');
  const duplicate = () => insert(picked().map(i => rows()[i]), Math.max(...sel) + 1, 'duplicate frames');
  async function copy(cut) {
    frameClip = { type, rows: picked().map(i => rows()[i]) };
    if (cut) await remove(); else toast(`Copied ${frameClip.rows.length} ${frameClip.rows.length === 1 ? 'frame' : 'frames'}`);
  }
  async function paste() {
    if (!frameClip) throw new Error('No frames have been copied yet');
    if (frameClip.type !== type) throw new Error('These frames use other pictures and don\'t fit here');
    await insert(frameClip.rows, rows().length ? Math.max(...sel) + 1 : 0, 'paste frames');
  }
  async function remove() {
    const gone = new Set(sel);
    if (gone.size === rows().length && !await confirm('Delete the whole action?', `These are all frames of ${actionTitle(action)}.`, 'Delete')) return;
    cur = Math.max(0, Math.min(...gone) - 1); sel = new Set([cur]);
    await save(rows().filter((_, i) => !gone.has(i)), 'delete frames');
  }
  function moveTo(target) {
    const p = picked();
    if (p.includes(target)) return drawStrip();
    const moving = p.map(i => rows()[i]), rest = rows().filter((_, i) => !sel.has(i)), at = target - p.filter(i => i < target).length;
    rest.splice(at, 0, ...moving);
    sel = new Set(moving.map((_, i) => at + i)); cur = at;
    save(rest, 'reorder frames');
  }
  function shift(d) {
    const p = picked();
    if (d < 0 ? p[0] === 0 : p.at(-1) === rows().length - 1) return;
    const next = rows().slice();
    for (const i of d < 0 ? p : p.reverse()) [next[i], next[i + d]] = [next[i + d], next[i]];
    sel = new Set([...sel].map(i => i + d)); cur += d;
    save(next, 'reorder frames');
  }
  function stripKey(e) {
    const k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey, run = fn => { e.preventDefault(); e.stopPropagation(); attempt(fn); };
    if (ctrl && k === 'c') run(() => copy(false));
    else if (ctrl && k === 'x') run(() => copy(true));
    else if (ctrl && k === 'v') run(paste);
    else if (ctrl && k === 'd') run(duplicate);
    else if (ctrl && k === 'a') run(() => { rows().forEach((_, i) => sel.add(i)); drawStrip(); drawNums(); drawSheet(); });
    else if (k === 'delete') run(remove);
    else if (k === 'arrowleft' || k === 'arrowright') run(() => { const n = Math.max(0, Math.min(rows().length - 1, cur + (k === 'arrowleft' ? -1 : 1))); select(n); strip.children[n]?.scrollIntoView({ block: 'nearest', inline: 'nearest' }); });
  }
  function frameMenu(e) {
    const r = rows()[cur], pic = picOf(r), region = { path: pic, x: r.x, y: r.y, w: r.w, h: r.h };
    menu(e, [{ label: 'Copy', key: 'Ctrl+C', run: () => copy(false) }, { label: 'Cut', key: 'Ctrl+X', run: () => copy(true) }, { label: 'Paste after', key: 'Ctrl+V', disabled: !frameClip, run: paste }, { label: 'Duplicate', key: 'Ctrl+D', run: duplicate }, null,
      { label: 'Copy as image', disabled: !pic, run: async () => { await copyImage(await readPixels(pic, region)); toast('The image is on the clipboard'); } },
      { label: 'Paste image into frame…', disabled: !pic, run: async () => { const image = await pasteImage(); if (!image) throw new Error('There is no image on the clipboard'); await placeImage({ ...region, image }); } },
      { label: 'Replace frame picture…', disabled: !pic, run: replaceFrame }, null, { label: 'Delete', key: 'Del', danger: true, run: remove }]);
  }

  // ---- numbers
  function drawNums() {
    if (!nums) return;
    const r = rows()[cur];
    if (!r) return void clear(nums);
    const f = frame(r), many = sel.size > 1;
    const num = (label, value, apply, attrs = {}) => h('label', {}, label, h('input', { type: 'number', value, ...attrs, onchange: e => {
      const v = Math.round(+e.target.value);
      if (!Number.isFinite(v)) return;
      change(`${label.toLowerCase()} ${v}`, x => apply(x, v));
    } }));
    clear(nums, h('h3', { style: { gridColumn: '1 / -1' } }, many ? `${sel.size} frames` : `Frame ${cur + 1}`), many && h('p.muted', { style: { gridColumn: '1 / -1' } }, 'A new value is set in all of them.'),
      num('Position X', f.ox, (x, v) => ({ ...x, ox: v + Math.trunc(x.w / 2) }), { title: 'Left edge, counted from the middle of the object' }), num('Position Y', f.oy, (x, v) => ({ ...x, oy: v + Math.trunc(x.h / 2) }), { title: 'Top edge, counted from the feet. Negative is up' }),
      num('Left', r.x, (x, v) => withRect(x, { x: v, y: x.y, w: x.w, h: x.h }), { min: 0 }), num('Top', r.y, (x, v) => withRect(x, { x: x.x, y: v, w: x.w, h: x.h }), { min: 0 }),
      num('Width', r.w, (x, v) => withRect(x, { x: x.x, y: x.y, w: v, h: x.h }), { min: 0 }), num('Height', r.h, (x, v) => withRect(x, { x: x.x, y: x.y, w: x.w, h: v }), { min: 0 }),
      'delay' in r && num('Delay (1/60 s)', r.delay, (x, v) => ({ ...x, delay: v }), { min: 0 }), num('Picture number', r.pic, (x, v) => { if (v < 0 || v > PICTURES[type][0]) throw new Error(`The picture number has to be between 0 and ${PICTURES[type][0]}`); return { ...x, pic: v }; }, { min: 0, max: PICTURES[type][0] }));
  }

  // ---- preview
  const origin = () => ({ x: Math.round(stage.width / 2), y: Math.round(stage.height * 0.8) });
  function paintStage() {
    if (!stage?.isConnected || !values) return;
    const w = stage.clientWidth, d = stage.clientHeight;
    if (stage.width !== w || stage.height !== d) { stage.width = w; stage.height = d; }
    const ctx = stage.getContext('2d'), o = origin(), all = rows(), line = getComputedStyle(stage).getPropertyValue('color');
    ctx.clearRect(0, 0, w, d);
    ctx.globalAlpha = 0.35; ctx.fillStyle = line; ctx.fillRect(0, o.y, w, 1); ctx.fillRect(o.x, 0, 1, d); ctx.globalAlpha = 1;
    if (!all.length) return;
    const place = f => stageDrag && !playing ? { ...f, ox: f.ox + stageDrag.dx, oy: f.oy + stageDrag.dy } : f;
    if (body && showBody) { const a = body.actions.find(x => x.index === action); if (a) drawFrame(ctx, null, a.frames[cur % a.frames.length], o.x, o.y, { scale: zoom, flip }); }
    if (showBody) layers.forEach((s, i) => { const f = i !== source && s?.path === src().path && s.actions.find(x => x.index === action)?.frames[cur]; if (f) drawFrame(ctx, null, f, o.x, o.y, { scale: zoom, flip }); });
    if (onion && !playing && all.length > 1) { ctx.globalAlpha = 0.3; for (const n of new Set([cur - 1, cur + 1])) if (all[n]) drawFrame(ctx, null, frame(all[n]), o.x, o.y, { scale: zoom, flip }); ctx.globalAlpha = 1; }
    drawFrame(ctx, null, place(frame(all[cur] ?? all[0])), o.x, o.y, { scale: zoom, flip });
  }
  function tick(now) {
    if (dead) return;
    const n = rows().length;
    if (playing && n > 0 && now - since >= Math.max(1, ticks(cur)) * TICK / speed) { since = now; cur = (cur + 1) % n; markFrame(); }
    paintStage();
    raf = requestAnimationFrame(tick);
  }
  function stageDown(e) {
    if (e.button || playing) return void (playing && toast('Pause and select a frame to move it'));
    stage.setPointerCapture(e.pointerId);
    stageDrag = { x: e.clientX, y: e.clientY, dx: 0, dy: 0 };
  }
  function stageMove(e) {
    if (!stageDrag) return;
    stageDrag.dx = Math.round((e.clientX - stageDrag.x) / zoom) * (flip ? -1 : 1);
    stageDrag.dy = Math.round((e.clientY - stageDrag.y) / zoom);
  }
  async function stageUp() {
    const s = stageDrag;
    if (s && (s.dx || s.dy)) await change('move', r => ({ ...r, ox: r.ox + s.dx, oy: r.oy + s.dy }));
    stageDrag = null;
  }

  // ---- sheet
  const EDGE = 5;
  async function drawSheet(reveal) {
    if (!sheet) return;
    const mine = sheet, r = rows()[cur], pic = r && picOf(r), b = await loadPicture(pic);
    if (mine !== sheet) return;
    if (!b) { mine.width = 300; mine.height = 60; const c = mine.getContext('2d'); c.fillStyle = getComputedStyle(mine).color; c.fillText(pic ? `${pic} doesn't exist` : 'This frame has no picture', 10, 34); return; }
    const z = sheetZoom, ctx = mine.getContext('2d'), accent = getComputedStyle(document.documentElement).getPropertyValue('--spr') || '#e0218a';
    mine.width = b.width * z; mine.height = b.height * z;
    ctx.imageSmoothingEnabled = false;
    ctx.drawImage(b, 0, 0, mine.width, mine.height);
    rows().forEach((x, i) => {
      if (x.pic !== r.pic) return;
      const q = sheetDrag && i === cur ? sheetDrag.rect : x;
      ctx.lineWidth = i === cur ? 2 : 1;
      ctx.strokeStyle = i === cur ? accent : sel.has(i) ? '#f6a' : '#29c';
      ctx.setLineDash(sel.has(i) ? [] : [4, 3]);
      ctx.strokeRect(q.x * z + 0.5, q.y * z + 0.5, q.w * z - 1, q.h * z - 1);
    });
    if (reveal === true && !sheetDrag) {
      const box = sheetBox;
      if (r.x * z < box.scrollLeft || (r.x + r.w) * z > box.scrollLeft + box.clientWidth) box.scrollLeft = Math.max(0, r.x * z - 40);
      if (r.y * z < box.scrollTop || (r.y + r.h) * z > box.scrollTop + box.clientHeight) box.scrollTop = Math.max(0, r.y * z - 40);
    }
  }
  /** Which edges of the current rectangle are at the point: { l, r, t, b, inside } */
  function hit(px, py) {
    const q = rows()[cur], m = EDGE / sheetZoom;
    if (!q || px < q.x - m || px > q.x + q.w + m || py < q.y - m || py > q.y + q.h + m) return null;
    return { l: Math.abs(px - q.x) <= m, r: Math.abs(px - q.x - q.w) <= m, t: Math.abs(py - q.y) <= m, b: Math.abs(py - q.y - q.h) <= m };
  }
  const point = e => { const b = sheet.getBoundingClientRect(); return [(e.clientX - b.left) / sheetZoom, (e.clientY - b.top) / sheetZoom]; };
  function sheetDown(e) {
    if (e.button) return;
    const [x, y] = point(e);
    if (!hit(x, y)) {
      const r = rows()[cur], i = rows().findIndex(q => q.pic === r?.pic && x >= q.x && x < q.x + q.w && y >= q.y && y < q.y + q.h);
      if (i < 0) return;
      select(i, e);
    } else if (playing) select(cur);
    const g = hit(x, y);
    if (!g) return;
    sheet.setPointerCapture(e.pointerId);
    const { x: rx, y: ry, w, h: rh } = rows()[cur];
    sheetDrag = { x, y, g, start: { x: rx, y: ry, w, h: rh }, rect: { x: rx, y: ry, w, h: rh } };
  }
  function sheetMove(e) {
    const [x, y] = point(e);
    if (!sheetDrag) {
      const g = hit(x, y);
      sheet.style.cursor = !g ? 'crosshair' : g.l && g.t || g.r && g.b ? 'nwse-resize' : g.r && g.t || g.l && g.b ? 'nesw-resize' : g.l || g.r ? 'ew-resize' : g.t || g.b ? 'ns-resize' : 'move';
      return;
    }
    const { g, start: s } = sheetDrag, W = sheet.width / sheetZoom, H = sheet.height / sheetZoom, clamp = (v, a, b) => Math.max(a, Math.min(b, v));
    const dx = Math.round(x - sheetDrag.x), dy = Math.round(y - sheetDrag.y), q = { ...s };
    if (!(g.l || g.r || g.t || g.b)) { q.x = clamp(s.x + dx, 0, W - s.w); q.y = clamp(s.y + dy, 0, H - s.h); }
    if (g.r) q.w = clamp(s.w + dx, 1, W - s.x); else if (g.l) { q.x = clamp(s.x + dx, 0, s.x + s.w - 1); q.w = s.x + s.w - q.x; }
    if (g.b) q.h = clamp(s.h + dy, 1, H - s.y); else if (g.t) { q.y = clamp(s.y + dy, 0, s.y + s.h - 1); q.h = s.y + s.h - q.y; }
    sheetDrag.rect = q;
    drawSheet();
  }
  async function sheetUp() {
    const s = sheetDrag;
    if (!s) return;
    const { g, start, rect } = s, moved = ['x', 'y', 'w', 'h'].some(k => start[k] !== rect[k]);
    if (moved) await save(rows().map((r, i) => i === cur ? withRect(r, rect, g.l || g.r || g.t || g.b) : r), moved && (g.l || g.r || g.t || g.b) ? 'resize rectangle' : 'move rectangle');
    sheetDrag = null;
    drawSheet();
  }

  // ---- pictures
  function needPicture() { if (!picOf(rows()[cur] ?? {})) throw new Error('This frame has no picture yet. Use "Use another picture" first.'); }
  async function replaceFrame() {
    needPicture();
    const r = rows()[cur], shared = rows().filter((x, i) => i !== cur && x.pic === r.pic && x.x === r.x && x.y === r.y).length;
    if (await replaceRegion({ path: picOf(r), x: r.x, y: r.y, w: r.w, h: r.h }) && shared) toast(`${shared} more ${shared === 1 ? 'frame shows' : 'frames show'} the same picture`);
  }
  async function choosePicture() {
    const prefix = src().pics, all = (await get('pics')).filter(p => p.path.toLowerCase().startsWith(prefix.toLowerCase()) && /_\d+\.dat$/i.test(p.path)).map(p => ({ ...p, n: +/_(\d+)\.dat$/i.exec(p.path)[1] })).sort((a, b) => a.n - b.n);
    const free = () => { let n = 1; const has = new Set(all.map(p => p.n)); while (has.has(n)) n++; return n; };
    const see = new IntersectionObserver(es => { for (const e of es) if (e.isIntersecting) { see.unobserve(e.target); e.target.src = e.target.dataset.src; } });
    const grid = h('div', { style: { display: 'grid', gridTemplateColumns: 'repeat(auto-fill, 110px)', gap: '6px', gridAutoRows: '132px', height: '55vh', overflow: 'auto', alignContent: 'start' } });
    let chosen = null;
    const show = q => clear(grid, all.filter(p => !q || String(p.n).startsWith(q)).map(p => {
      const img = h('img.checker', { alt: `Picture ${p.n}`, dataset: { src: `/api/pic?path=${encodeURIComponent(p.path)}` }, style: { width: '100px', height: '100px', objectFit: 'contain' } });
      see.observe(img);
      return h('button.quiet', { type: 'button', style: { display: 'grid', height: '132px', padding: '4px' }, onclick: () => { chosen = p.n; grid.closest('dialog').close(); } }, img, String(p.n));
    }));
    show('');
    const act = await dialog({ title: `Picture for ${sel.size === 1 ? 'the frame' : `${sel.size} frames`}`, width: 760, body: h('div.col', {}, h('input', { type: 'search', placeholder: 'Number', oninput: e => show(e.target.value.trim()) }), grid),
      buttons: [{ label: 'New from image…', value: 'new' }, { label: 'New blank', value: 'blank' }, { label: 'Cancel', value: null }] });
    see.disconnect();
    if (act) {
      const n = free(), path = `${prefix}${n}.dat`, [last, largest] = PICTURES[type];
      if (n > last) throw new Error(`The game can only load the pictures up to ${last} here`);
      if (act === 'new') {
        const [file] = await chooseFiles({ accept: 'image/*' });
        if (!file) return;
        const image = await decodeImage(file), side = Math.max(image.width, image.height) > 512 ? largest : 512;
        if (Math.max(image.width, image.height) > side) throw new Error(`The image is larger than ${side} × ${side}`);
        const px = blankPixels(side, side), from = image.getContext('2d').getImageData(0, 0, image.width, image.height).data;
        for (let y = 0; y < image.height; y++) px.data.set(from.subarray(y * image.width * 4, (y + 1) * image.width * 4), y * side * 4);
        await writePixels(path, px, { size: String(side), label: `Add picture ${n}` });
      } else await writePixels(path, blankPixels(512, 512), { size: '512', label: `Add picture ${n}` });
      chosen = n;
    }
    if (chosen !== null) await change(`use picture ${chosen}`, r => ({ ...r, pic: chosen }));
  }

  // ---- life
  function keys(e) {
    const d = { ArrowUp: [0, -1], ArrowDown: [0, 1], ArrowLeft: [-1, 0], ArrowRight: [1, 0] }[e.key];
    if (!d || playing || !e.target.closest?.('.main') || e.target.matches('input, select, textarea') || e.target === strip || document.querySelector('dialog[open]')) return;
    e.preventDefault();
    const n = e.shiftKey ? 10 : 1;
    change('move', r => ({ ...r, ox: r.ox + d[0] * n, oy: r.oy + d[1] * n }));
  }
  addEventListener('keydown', keys);
  main.tabIndex = -1;
  const offChange = on('change', () => { load().catch(() => {}); }), offTheme = on('theme', () => { paintStage(); });
  const off = () => { offChange(); offTheme(); };
  async function update(p) {
    const [t = 'npc', i, a] = p, nextType = TYPES.some(x => x[0] === t) ? t : 'npc', first = !list.type || nextType !== list.type;
    type = nextType;
    if (first) { list.type = type; const all = await list.load(type); id = i === undefined ? all.find(x => x.has)?.id ?? 1 : +i; } else id = i === undefined ? id : +i;
    for (const b of tabs.children) b.classList.toggle('on', b.dataset.t === type);
    list.select(id);
    source = null; cur = 0; sel = new Set([0]); playing = true; action = a === undefined ? null : +a;
    await load();
  }
  raf = requestAnimationFrame(tick);
  return update(params).then(() => ({ update, dispose() { dead = true; cancelAnimationFrame(raf); off(); list.dispose(); removeEventListener('keydown', keys); } }));
}

export default { id: 'sprites', title: 'Animations', order: 200, mount };
