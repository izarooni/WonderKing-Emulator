// The windows of the interface: a preview made from their sheets, in which elements can be selected, moved and resized.
import { edit, get, on, picUrl, setValues } from '../core/api.js';
import { copyRecords, pasteRecords, readClipboard } from '../core/clipboard.js';
import { recordForm, valueInput } from '../core/form.js';
import { replaceRegion } from '../core/image-edit.js';
import { attempt, clear, confirm, dialog, h, menu, toast } from '../core/ui.js';

const css = `
.uiw { display: grid; grid-template-columns: minmax(0, 1fr) 372px; height: 100%; }
.uiw-mid { display: flex; flex-direction: column; min-width: 0; min-height: 0; }
.uiw-stage { flex: 1; overflow: auto; min-height: 0; background-color: var(--bg); touch-action: none; }
.uiw-stage canvas { display: block; margin: 16px; cursor: default; }
.uiw-side { border-left: 1px solid var(--line); background: var(--panel); display: flex; flex-direction: column; min-height: 0; }
.uiw-parts { flex: 0 1 38%; min-height: 120px; overflow: auto; border-bottom: 1px solid var(--line); outline-offset: -2px; }
.uiw-props { flex: 1 1 62%; overflow: auto; min-height: 0; padding: 12px; display: grid; gap: 14px; align-content: start; }
.uiw-line { display: flex; gap: 8px; align-items: center; width: 100%; border: 0; border-radius: 0; background: none; text-align: left; padding: 2px 10px; min-height: 26px; justify-content: flex-start; }
.uiw-line.on { background: var(--accent-bg); }
.uiw-line.tab { padding-left: 26px; }
.uiw-line canvas { max-width: 96px; max-height: 20px; margin-left: auto; }
.uiw-item { display: grid; width: 100%; border: 0; border-radius: 0; background: none; text-align: left; padding: 4px 12px; min-height: 0; justify-items: start; gap: 0; }
.uiw-item.on { background: var(--accent-bg); }
.uiw-item > * { max-width: 100%; overflow: hidden; text-overflow: ellipsis; }
.uiw-item small { color: var(--muted); }
.uiw-group { position: sticky; top: 0; z-index: 1; background: var(--panel); font-size: 12px; padding: 8px 12px 3px; color: var(--muted); font-weight: 600; }
.uiw-props .fields { grid-template-columns: repeat(auto-fill, minmax(100px, 1fr)); }
.uiw-states { display: flex; gap: 10px; flex-wrap: wrap; } .uiw-states figure { margin: 0; display: grid; gap: 4px; justify-items: start; font-size: 12px; }
.uiw-states canvas { max-width: 300px; max-height: 120px; border: 1px solid var(--line); }
.uiw-sheet { position: relative; overflow: auto; max-height: 62vh; border: 1px solid var(--line); } .uiw-sheet canvas { display: block; cursor: crosshair; touch-action: none; }
@media (max-width: 1100px) { .uiw { grid-template-columns: minmax(0, 1fr) 300px; } }`;

const STATES = ['Normal', 'Mouse over', 'Pressed'], ZOOMS = [0.5, 1, 1.5, 2, 3, 4];
const NAMES = { buttons: 'Button', groups: 'Tab group', checks: 'Checkbox', labels: 'Text', inputs: 'Text input' };
const LISTS = { buttons: 'Buttons', groups: 'Tab groups', checks: 'Checkboxes', labels: 'Texts', inputs: 'Text inputs' };
const MAX = { buttons: 100, groups: 30, checks: 15, labels: 100, inputs: 15 }, MAX_TABS = 30;
const TAB = ['srcX', 'srcY', 'stacked', 'x', 'y', 'w', 'h', 'hitX', 'hitY', 'hitW', 'hitH'];
const store = { get: (k, d) => { try { return JSON.parse(localStorage.getItem(k)) ?? d; } catch { return d; } }, set: (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch { /* private window */ } } };
const clampInt = v => Math.max(-32768, Math.min(32767, Math.round(v)));

/** An element: { key, table, index, tab, v: values }. Its key stays the same while it is edited */
const keyOf = (table, index, tab) => tab === undefined ? `${table}:${index}` : `${table}:${index}:${tab}`;
const parseKey = k => { const [table, i, t] = k.split(':'); return { table, index: +i, tab: t === undefined ? undefined : +t }; };
/** Buttons without a place on the sheet, or as large as the window, only react to the mouse (see hasPicture in the format) */
const hasPicture = (e, w) => ['window', 'checks', 'groups'].includes(e.table) ? e.v.w > 0 && e.v.h > 0 : !['labels', 'inputs'].includes(e.table) && (e.v.srcX !== 0 || e.v.srcY !== 0) && e.v.w > 0 && e.v.h > 0
  && !(e.v.x === 0 && e.v.y === 0 && w.w > 60 && w.h > 60 && e.v.w >= w.w * 0.95 && e.v.h >= w.h * 0.9);

const images = new Map();
function image(url, ready) {
  let i = images.get(url);
  if (!i) {
    i = new Image();
    i.src = url;
    images.set(url, i);
    if (images.size > 40) images.delete(images.keys().next().value);
  }
  if (!i.complete) i.addEventListener('load', ready, { once: true });
  return i.complete && i.naturalWidth ? i : null;
}

/** Lets the user mark a rectangle on a sheet. Resolves to { x, y, w, h } or null */
function chooseRect(sheet, start, fixed) {
  let r = { ...start }, zoom = 1;
  const img = new Image(), canvas = h('canvas.checker.pixel'), box = h('div.uiw-sheet', {}, canvas);
  const nums = Object.fromEntries(['x', 'y', 'w', 'h'].map(k => [k, h('input', { type: 'number', min: 0, max: 2048, value: r[k], disabled: fixed && (k === 'w' || k === 'h'), style: { width: '74px' }, 'aria-label': k, oninput: e => { r[k] = +e.target.value || 0; draw(); } })]));
  function draw() {
    if (!img.naturalWidth) return;
    canvas.width = img.naturalWidth * zoom; canvas.height = img.naturalHeight * zoom;
    const c = canvas.getContext('2d');
    c.imageSmoothingEnabled = false;
    c.drawImage(img, 0, 0, canvas.width, canvas.height);
    c.lineWidth = 3; c.strokeStyle = '#000'; c.strokeRect(r.x * zoom, r.y * zoom, r.w * zoom, r.h * zoom);
    c.lineWidth = 1.5; c.strokeStyle = '#ff4fb0'; c.strokeRect(r.x * zoom, r.y * zoom, r.w * zoom, r.h * zoom);
    for (const k of Object.keys(nums)) if (document.activeElement !== nums[k]) nums[k].value = r[k];
  }
  img.onload = () => { draw(); box.scrollTo(r.x * zoom - 200, r.y * zoom - 150); };
  img.src = picUrl(sheet);
  canvas.addEventListener('pointerdown', e => {
    const at = ev => { const b = canvas.getBoundingClientRect(); return [Math.max(0, Math.min(img.naturalWidth, (ev.clientX - b.left) / zoom)), Math.max(0, Math.min(img.naturalHeight, (ev.clientY - b.top) / zoom))]; };
    const [sx, sy] = at(e);
    const inside = sx >= r.x && sy >= r.y && sx < r.x + r.w && sy < r.y + r.h, from = { ...r };
    canvas.setPointerCapture(e.pointerId);
    canvas.onpointermove = ev => {
      const [x, y] = at(ev);
      if (fixed || inside && !ev.shiftKey) r = { ...from, x: Math.round(Math.max(0, inside ? from.x + x - sx : x)), y: Math.round(Math.max(0, inside ? from.y + y - sy : y)) };
      else r = { x: Math.floor(Math.min(sx, x)), y: Math.floor(Math.min(sy, y)), w: Math.max(1, Math.ceil(Math.abs(x - sx))), h: Math.max(1, Math.ceil(Math.abs(y - sy))) };
      draw();
    };
    canvas.onpointerup = canvas.onpointercancel = () => { canvas.onpointermove = null; };
  });
  const zooms = h('select', { 'aria-label': 'Zoom', onchange: e => { zoom = +e.target.value; draw(); box.scrollTo(r.x * zoom - 200, r.y * zoom - 150); } }, [1, 2, 3, 4].map(z => h('option', { value: z }, `${z * 100}%`)));
  return dialog({
    title: `Place on ${sheet.split('/').pop()}`, width: 900,
    body: h('div.col', {}, h('div.row', {}, ...[['x', 'X'], ['y', 'Y'], ['w', 'Width'], ['h', 'Height']].flatMap(([k, t]) => [h('span.muted', {}, t), nums[k]]), h('span.spacer'), zooms), box,
      h('p.muted', {}, 'Drag the frame to move it, or draw a new one next to it. Shift draws a new one inside.')),
    buttons: [{ label: 'Cancel', value: null }, { label: 'Use this place', primary: true, run: () => r }],
  });
}

export default {
  id: 'ui', title: 'Interface', order: 110,
  async mount(el, params) {
    let list = [], sheets = [], doc = null, path = null, selection = new Set(), hover = null, drag = null, state = 0, frames = false, off = { x: 0, y: 0 }, turn = 0, form = null;
    let zoom = store.get('wkem-ui-zoom', 1), onlyUsed = store.get('wkem-ui-used', true);
    const own = store.get('wkem-ui-sheets', {}); // sheets the user chose: { path: { window, buttons, 'buttons:3' } }

    // ---- list of windows
    const names = h('div.scroll.grow', { style: { overflowX: 'hidden' } }), search = h('input.grow', { type: 'search', placeholder: 'Find a window', oninput: () => drawList() });
    const used = h('input', { type: 'checkbox', checked: onlyUsed, onchange: e => { onlyUsed = e.target.checked; store.set('wkem-ui-used', onlyUsed); drawList(); } });
    const count = h('span.muted.spacer', { style: { textAlign: 'right' } });
    const side = h('div.side', {}, h('div.bar', {}, search, h('label.row', { style: { width: '100%' }, title: 'The game never opens the other files, changing them has no effect' }, used, 'Only windows the game uses', count)), names);
    const main = h('div.main', { style: { overflow: 'hidden' } });
    el.append(h('style', {}, css), h('div.split', {}, side, main));
    const short = p => p.replace(/^value\//, '').replace(/\.dat$/i, '');
    function drawList() {
      const q = search.value.trim().toLowerCase(), groups = new Map();
      const shown = list.filter(w => (w.used || !onlyUsed || w.path === path) && (!q || `${w.title} ${w.path} ${w.group}`.toLowerCase().includes(q)));
      for (const w of shown) { if (!groups.has(w.group)) groups.set(w.group, []); groups.get(w.group).push(w); }
      count.textContent = String(shown.length);
      clear(names, [...groups].sort(([a], [b]) => a.localeCompare(b)).map(([g, ws]) => [h('div.uiw-group', {}, g), ws.sort((a, b) => a.title.localeCompare(b.title, 'en', { numeric: true })).map(w =>
        h(`button.uiw-item${w.path === path ? '.on' : ''}`, { type: 'button', onclick: () => { location.hash = `#/ui/${short(w.path)}`; } }, h('span', {}, w.title, !w.used && h('span.muted', {}, ' (not used)')), h('small', {}, short(w.path))))]),
      !shown.length && h('p.empty', {}, onlyUsed ? 'No window the game uses has this name. Untick the box to search in all files.' : 'No window has this name.'));
    }

    // ---- the open window
    const canvas = h('canvas.checker'), stage = h('div.uiw-stage', { tabIndex: 0, 'aria-label': 'Preview of the window' }, canvas), parts = h('div.uiw-parts', { tabIndex: 0, 'aria-label': 'Elements' }), props = h('div.uiw-props');
    const head = h('div.bar');
    const w = () => doc.window.values;
    const element = key => {
      const { table, index, tab } = parseKey(key);
      const r = table === 'window' ? doc.window : doc[table]?.[index], v = tab === undefined ? r?.values : r?.values.tabs[tab];
      return v && { key, table, index, tab, r, v };
    };
    /** Everything with a rectangle, in the order the game draws it */
    const elements = () => [element('window:0'), ...doc.buttons.map((_, i) => element(keyOf('buttons', i))), ...doc.groups.flatMap((g, i) => g.values.tabs.map((_, t) => element(keyOf('groups', i, t)))),
      ...['checks', 'labels', 'inputs'].flatMap(t => doc[t].map((_, i) => element(keyOf(t, i))))];
    const labelOf = e => e.table === 'window' ? 'Window' : e.tab !== undefined ? `Tab ${e.tab}` : e.r.label;
    const sheetKey = e => e.table === 'window' || e.table === 'buttons' && !own[path]?.[e.key] && !doc.sheets.byButton?.[e.index] ? e.table : e.table === 'buttons' ? e.key : e.table;
    const sheetOf = e => own[path]?.[e.key] ?? (e.table === 'buttons' ? doc.sheets.byButton?.[e.index] : undefined) ?? own[path]?.[e.table] ?? doc.sheets[e.table] ?? (e.table === 'window' ? null : own[path]?.buttons ?? doc.sheets.buttons ?? null);
    const isGuess = e => !own[path]?.[e.key] && !own[path]?.[e.table] && doc.sheets.guessed?.some(k => k === e.table || k === 'byButton' && doc.sheets.byButton?.[e.index] && e.table === 'buttons');
    const setSheet = (key, sheet) => { (own[path] ??= {})[key] = sheet; if (!sheet) delete own[path][key]; store.set('wkem-ui-sheets', own); drawAll(); };

    /** Place of the picture for a state. Checkboxes have a second strip for when they are on */
    function source(e, s = state, checked = e.v.checked) {
      const { v } = e;
      if (e.table === 'window') return { x: v.srcX, y: v.srcY, w: v.w, h: v.h };
      const x = e.table === 'checks' && checked ? v.srcX2 : v.srcX, y = e.table === 'checks' && checked ? v.srcY2 : v.srcY, stacked = e.table === 'checks' && checked ? v.stacked2 : v.stacked;
      return { x: x + (stacked ? 0 : s * v.w), y: y + (stacked ? s * v.h : 0), w: v.w, h: v.h };
    }
    /** Rectangle in the window; the window itself is at 0, 0. A drag shows its result before it is staged */
    function place(e) {
      const d = drag?.moved && selection.has(e.key) ? drag : null, base = e.table === 'window' ? { x: 0, y: 0 } : e.v;
      return { x: base.x + (d && !d.size ? d.dx : 0), y: base.y + (d && !d.size ? d.dy : 0), w: Math.max(1, e.v.w + (d?.size ? d.dx : 0)), h: Math.max(1, e.v.h + (d?.size ? d.dy : 0)) };
    }
    const layerOn = e => e.table !== 'window' && (e.table !== 'labels' && e.table !== 'inputs' || frames);

    function draw() {
      if (!doc) return;
      const all = elements(), rects = all.map(e => ({ e, p: place(e) }));
      if (!drag) { // the stage doesn't jump while dragging
        const seen = rects.filter(({ p }) => p.w > 0 && p.h > 0 && p.x > -2000 && p.y > -2000 && p.x < 3000 && p.y < 3000);
        const x0 = Math.min(0, ...seen.map(r => r.p.x)), y0 = Math.min(0, ...seen.map(r => r.p.y));
        off = { x: -x0, y: -y0 };
        const cw = Math.max(40, ...seen.map(r => r.p.x + r.p.w)) - x0, ch = Math.max(40, ...seen.map(r => r.p.y + r.p.h)) - y0;
        canvas.width = Math.ceil((cw + 1) * zoom); canvas.height = Math.ceil((ch + 1) * zoom);
      }
      const c = canvas.getContext('2d');
      c.setTransform(1, 0, 0, 1, 0, 0);
      c.clearRect(0, 0, canvas.width, canvas.height);
      c.setTransform(zoom, 0, 0, zoom, off.x * zoom, off.y * zoom);
      c.imageSmoothingEnabled = zoom < 1;
      for (const { e, p } of rects) {
        if (e.table === 'labels' || e.table === 'inputs') { if (frames || selection.has(e.key)) text(c, e, p); continue; }
        const sheet = sheetOf(e), img = sheet && hasPicture(e, w()) && image(picUrl(sheet), draw);
        if (!img) continue;
        const pressed = e.tab !== undefined && doc.groups[e.index].values.selected === e.tab ? 2 : state, s = source(e, pressed);
        c.drawImage(img, s.x, s.y, s.w, s.h, p.x, p.y, s.w, s.h);
      }
      const line = (p, color, dash = []) => {
        c.lineWidth = 1 / zoom; c.setLineDash(dash.map(d => d / zoom)); c.strokeStyle = color;
        c.strokeRect(p.x + 0.5 / zoom, p.y + 0.5 / zoom, Math.max(1, p.w) - 1 / zoom, Math.max(1, p.h) - 1 / zoom);
        c.setLineDash([]);
      };
      const frame = (p, color, dash) => { line({ x: p.x - 1 / zoom, y: p.y - 1 / zoom, w: p.w + 2 / zoom, h: p.h + 2 / zoom }, '#000a'); line(p, color, dash); };
      if (frames) for (const { e, p } of rects) if (e.table !== 'window') frame(p, { labels: '#5fd0ff', inputs: '#7dff9b' }[e.table] ?? '#ffd24a', hasPicture(e, w()) ? [] : [4, 3]);
      if (hover && !selection.has(hover)) { const e = element(hover); if (e) frame(place(e), '#ffffff', [3, 3]); }
      for (const key of selection) {
        const e = element(key);
        if (!e) continue;
        const p = place(e);
        frame(p, '#ff4fb0');
        if (selection.size === 1) { c.fillStyle = '#ff4fb0'; c.fillRect(p.x + p.w - 4 / zoom, p.y + p.h - 4 / zoom, 8 / zoom, 8 / zoom); }
      }
    }
    /** The text itself comes from the game, so the preview shows the name of the element [0042E220] */
    function text(c, e, p) {
      const rgb = a => `rgb(${a.map(x => Math.max(0, Math.min(255, x))).join(',')})`, { v } = e;
      const s = e.table === 'inputs' ? `Input ${e.index}` : v.map !== undefined ? '' : `Text ${e.index}`;
      if (!s) return;
      c.save();
      c.beginPath(); c.rect(p.x, p.y, Math.max(p.w, 1), Math.max(p.h, 1)); c.clip();
      c.font = `${v.effect === 4 ? 'bold ' : ''}12px Gulim, Tahoma, sans-serif`; c.textBaseline = 'top';
      const align = e.table === 'inputs' ? 0 : v.align, x = p.x + ([0, p.w / 2, p.w][align] ?? 0);
      c.textAlign = ['left', 'center', 'right'][align] ?? 'left';
      const around = (color, d) => { c.fillStyle = color; for (const [a, b] of [[-d, 0], [d, 0], [0, -d], [0, d]]) c.fillText(s, x + a, p.y + 1 + b); };
      if (v.effect === 3) around(rgb(v.outline2), 2);
      if (v.effect >= 1 && v.effect <= 3) around(rgb(v.effect === 1 ? v.outline2 : v.outline), 1);
      c.fillStyle = rgb(v.color);
      c.fillText(s, x, p.y + 1);
      c.restore();
    }

    // ---- selecting and dragging
    const point = ev => { const b = canvas.getBoundingClientRect(); return { x: (ev.clientX - b.left) / zoom - off.x, y: (ev.clientY - b.top) / zoom - off.y }; };
    /** The smallest element under the mouse; click areas as large as the window are only found in the list */
    function hit({ x, y }) {
      const win = w(), found = elements().filter(e => {
        if (e.table !== 'window' && !layerOn(e) && !selection.has(e.key)) return false;
        const p = place(e);
        return x >= p.x && y >= p.y && x < p.x + p.w && y < p.y + p.h && !(e.table === 'buttons' && !hasPicture(e, win) && p.w >= win.w * 0.95 && p.h >= win.h * 0.9);
      });
      return found.sort((a, b) => a.v.w * a.v.h - b.v.w * b.v.h || (b.table === 'window' ? -1 : 0))[0]?.key ?? null;
    }
    const grip = p => { if (selection.size !== 1) return false; const e = element([...selection][0]); if (!e) return false; const r = place(e); return Math.abs(p.x - r.x - r.w) <= 7 / zoom && Math.abs(p.y - r.y - r.h) <= 7 / zoom; };
    function select(key, add = false) {
      if (add && key) selection.has(key) ? selection.delete(key) : selection.add(key);
      else selection = new Set(key ? [key] : []);
      drawAll();
    }
    canvas.addEventListener('pointerdown', ev => {
      stage.focus({ preventScroll: true });
      if (ev.button) return;
      const p = point(ev), size = grip(p), key = size ? [...selection][0] : hit(p);
      if (!size) {
        if (ev.ctrlKey || ev.shiftKey) { if (key) select(key, true); return; }
        if (!key || !selection.has(key)) select(key);
      }
      if (!key) return;
      drag = { size, dx: 0, dy: 0, sx: p.x, sy: p.y, moved: false };
      canvas.setPointerCapture(ev.pointerId);
    });
    canvas.addEventListener('pointermove', ev => {
      const p = point(ev);
      if (!drag) {
        const next = hit(p), e = next && element(next);
        canvas.style.cursor = grip(p) ? 'nwse-resize' : next && next !== 'window:0' ? 'move' : 'default';
        if (next !== hover) { hover = next; canvas.title = e ? `${labelOf(e)}${e.tab === undefined ? '' : ` of ${e.r.label.toLowerCase()}`}` : ''; draw(); }
        return;
      }
      drag.dx = Math.round(p.x - drag.sx); drag.dy = Math.round(p.y - drag.sy);
      if (ev.shiftKey && !drag.size) Math.abs(drag.dx) > Math.abs(drag.dy) ? drag.dy = 0 : drag.dx = 0;
      if (!drag.moved && Math.hypot(drag.dx, drag.dy) * zoom < 3) return;
      drag.moved = !(selection.has('window:0') && !drag.size); // the place of the window is its field, the preview always starts at its corner
      draw();
    });
    const stop = ev => {
      const d = drag;
      if (!d) return;
      if (!d.moved || ev.type === 'pointercancel' || !d.dx && !d.dy) { drag = null; draw(); return; }
      attempt(async () => { try { await (d.size ? resize(d.dx, d.dy) : move(d.dx, d.dy)); } finally { drag = null; draw(); } });
    };
    canvas.addEventListener('pointerup', stop); canvas.addEventListener('pointercancel', stop);
    canvas.addEventListener('pointerleave', () => { if (hover) { hover = null; draw(); } });

    /** Stages changed values of elements as one step. Tabs are rows in the record of their group */
    function change(changes, label) {
      const ops = [], groups = new Map();
      for (const [key, values] of changes) {
        const { table, index, tab } = parseKey(key);
        if (tab === undefined) { ops.push({ op: 'set', table, index, values }); continue; }
        if (!groups.has(index)) groups.set(index, doc.groups[index].values.tabs.map(t => ({ ...t })));
        Object.assign(groups.get(index)[tab], values);
      }
      for (const [index, tabs] of groups) ops.push({ op: 'set', table: 'groups', index, values: { tabs } });
      return edit(path, ops, label);
    }
    const chosen = () => [...selection].map(element).filter(Boolean);
    const what = es => es.length === 1 ? labelOf(es[0]).toLowerCase() : `${es.length} elements`;
    /** The click area moves along, unless it is 0 (= the picture) */
    const move = (dx, dy) => {
      const es = chosen().filter(e => e.table !== 'window');
      if (!es.length) return;
      return change(es.map(e => [e.key, { x: clampInt(e.v.x + dx), y: clampInt(e.v.y + dy), ...e.v.hitX && { hitX: clampInt(e.v.hitX + dx) }, ...e.v.hitY && { hitY: clampInt(e.v.hitY + dy) } }]), `Move ${what(es)}`);
    };
    const resize = (dx, dy) => {
      const [e] = chosen(), nw = clampInt(Math.max(1, e.v.w + dx)), nh = clampInt(Math.max(1, e.v.h + dy));
      return change([[e.key, { w: nw, h: nh, ...e.v.hitW && e.v.hitW === e.v.w && { hitW: nw }, ...e.v.hitH && e.v.hitH === e.v.h && { hitH: nh } }]], `Resize ${what([e])}`);
    };

    // ---- cut, copy, paste, add, delete. A tab is copied as a button, they have the same 22 bytes
    const tabHex = e => e.r.hex.slice(8 + e.tab * 44, 8 + (e.tab + 1) * 44);
    const fromHex = hex => Object.fromEntries(TAB.map((k, i) => [k, new DataView(Uint8Array.from(hex.match(/../g), x => parseInt(x, 16)).buffer).getInt16(i * 2, true)]));
    const kind = es => { const kinds = new Set(es.map(e => e.tab === undefined ? e.table : 'buttons')); if (kinds.size !== 1) throw new Error('Select elements of one kind, for example only buttons'); return [...kinds][0]; };
    async function copy(cut = false) {
      const es = chosen().filter(e => e.table !== 'window');
      if (!es.length) throw new Error('Select an element first');
      es.sort((a, b) => a.index - b.index || (a.tab ?? 0) - (b.tab ?? 0));
      const table = kind(es);
      await copyRecords({ path, format: 'layouts', table, records: es.map(e => ({ hex: e.tab === undefined ? e.r.hex : tabHex(e), label: labelOf(e) })) });
      if (cut) await remove('Cut'); else toast(`Copied ${what(es)}`);
    }
    async function paste() {
      const c = await readClipboard(), table = c?.kind?.match(/^layouts\/(\w+)$/)?.[1];
      if (!c) throw new Error('Nothing has been copied yet');
      if (!NAMES[table]) throw new Error('What you copied is not an element of a window');
      const [e] = chosen();
      if (table === 'buttons' && e?.table === 'groups') return addTabs(e.index, c.records.map(r => fromHex(r.hex)), 'Paste tab');
      select2(table, await pasteRecords({ path, format: 'layouts', table }));
    }
    const select2 = async (table, indexes) => { await load(); selection = new Set(indexes.map(i => table === 'groups' ? keyOf('groups', i, 0) : keyOf(table, i))); drawAll(); };
    async function addTabs(index, tabs, label) {
      const old = doc.groups[index].values.tabs;
      if (old.length + tabs.length > MAX_TABS) throw new Error(`A tab group can have ${MAX_TABS} tabs`);
      await setValues(path, 'groups', index, { tabs: [...old, ...tabs] }, label);
      await load(); selection = new Set(tabs.map((_, i) => keyOf('groups', index, old.length + i))); drawAll();
    }
    async function duplicate() {
      const es = chosen().filter(e => e.table !== 'window');
      if (!es.length) throw new Error('Select an element first');
      kind(es);
      const shift = v => ({ ...v, x: clampInt(v.x + 8), y: clampInt(v.y + 8), ...v.hitX && { hitX: clampInt(v.hitX + 8) }, ...v.hitY && { hitY: clampInt(v.hitY + 8) } });
      if (es[0].tab !== undefined) return addTabs(es[0].index, es.map(e => shift(e.v)), 'Duplicate tab');
      const { table } = es[0];
      const at = await edit(path, { op: 'insert', table, records: es.map(e => { const v = shift(e.v); return { hex: e.r.hex, values: { x: v.x, y: v.y, ...v.hitX && { hitX: v.hitX }, ...v.hitY && { hitY: v.hitY } } }; }) }, `Duplicate ${what(es)}`);
      await select2(table, at);
    }
    async function remove(verb = 'Delete') {
      const es = chosen().filter(e => e.table !== 'window');
      if (!es.length) throw new Error('Select an element first');
      const ops = [], tables = Map.groupBy(es.filter(e => e.tab === undefined), e => e.table), tabs = Map.groupBy(es.filter(e => e.tab !== undefined), e => e.index), empty = [];
      for (const [index, gone] of tabs) {
        const left = doc.groups[index].values.tabs.filter((_, i) => !gone.some(e => e.tab === i));
        if (left.length) ops.push({ op: 'set', table: 'groups', index, values: { tabs: left, selected: Math.min(doc.groups[index].values.selected, left.length - 1) } }); else empty.push(index);
      }
      if (empty.length) ops.push({ op: 'delete', table: 'groups', indexes: empty });
      for (const [table, list_] of tables) ops.push({ op: 'delete', table, indexes: list_.map(e => e.index) });
      // the client finds elements by their number
      const shifts = es.some(e => e.tab !== undefined ? e.tab < e.r.values.tabs.length - 1 : e.index < doc[e.table].length - 1) || empty.some(i => i < doc.groups.length - 1);
      if (doc.used && shifts && !await confirm(`${verb} ${what(es)}?`, 'The game finds elements by their number. Everything after it moves up by one, so other buttons and texts of this window will do something else. To only hide a button, set its width and height to 0.', verb)) return;
      selection = new Set();
      form?.dispose?.(); // it would ask for the deleted record
      await edit(path, ops, `${verb} ${what(es)}`);
    }
    async function hide() {
      const es = chosen().filter(e => e.table !== 'window');
      await change(es.map(e => [e.key, { w: 0, h: 0, ...'hitX' in e.v && { hitX: 0, hitY: 0, hitW: 0, hitH: 0 } }]), `Hide ${what(es)}`);
    }
    async function add(table) {
      const like = chosen().find(e => e.table === table && e.tab === undefined) ?? (doc[table].length ? element(keyOf(table, doc[table].length - 1)) : null);
      const x = Math.max(0, Math.round(w().w / 2 - 40)), y = Math.max(0, Math.round(w().h / 2 - 10));
      const button = { srcX: 1, srcY: 0, stacked: 0, x, y, w: 80, h: 20, hitX: 0, hitY: 0, hitW: 0, hitH: 0 };
      const letters = { effect: 0, color: [255, 255, 255], outline: [30, 30, 30], outline2: [30, 30, 30], x, y, w: 100, h: 15 };
      const values = { buttons: button, groups: { selected: 0, tabs: [button] }, checks: { srcX: 1, srcX2: 1, x, y, w: 14, h: 14 }, labels: letters, inputs: { ...letters, maxLength: 16 } }[table];
      if (table !== 'groups' && like && like.v.w > 0) Object.assign(values, like.v, { x, y }, 'hitX' in like.v ? { hitX: 0, hitY: 0, hitW: 0, hitH: 0 } : {});
      delete values.map;
      const at = await edit(path, { op: 'insert', table, records: [{ values }] }, `Add ${NAMES[table].toLowerCase()}`);
      await select2(table, at);
      if (doc.used) toast('Added at the end. The game only uses as many elements as its own code asks for.');
    }
    const addMenu = e => menu(e, [...Object.entries(NAMES).map(([t, name]) => ({ label: name, disabled: doc[t].length >= MAX[t], run: () => add(t) })),
      chosen()[0]?.table === 'groups' && null, chosen()[0]?.table === 'groups' && { label: 'Tab in this group', run: () => { const e_ = chosen()[0], t = e_.r.values.tabs.at(-1); return addTabs(e_.index, [{ ...t, x: clampInt(t.x + t.w), hitX: t.hitX ? clampInt(t.hitX + t.w) : 0 }], 'Add tab'); } }]);
    const contextMenu = ev => {
      if (ev.target === canvas) { const key = hit(point(ev)); if (key && !selection.has(key)) select(key); }
      const none = !chosen().some(e => e.table !== 'window'), [one] = chosen();
      menu(ev, [{ label: 'Cut', key: 'Ctrl+X', disabled: none, run: () => copy(true) }, { label: 'Copy', key: 'Ctrl+C', disabled: none, run: () => copy() }, { label: 'Paste', key: 'Ctrl+V', run: paste }, { label: 'Duplicate', key: 'Ctrl+D', disabled: none, run: duplicate }, null,
        one && hasPicture(one, w()) && sheetOf(one) && { label: 'Replace picture…', run: () => replace(one, state) }, { label: 'Hide', disabled: none, run: hide }, { label: 'Delete', key: 'Del', danger: true, disabled: none, run: () => remove() }]);
    };
    for (const box of [stage, parts]) {
      box.addEventListener('contextmenu', contextMenu);
      box.addEventListener('keydown', e => {
        const k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey;
        const arrow = { arrowleft: [-1, 0], arrowright: [1, 0], arrowup: [0, -1], arrowdown: [0, 1] }[k];
        const run = ctrl && { c: () => copy(), x: () => copy(true), v: paste, d: duplicate, a: () => { selection = new Set(elements().filter(x => x.table === (chosen()[0]?.table ?? 'buttons')).map(x => x.key)); drawAll(); } }[k]
          || !ctrl && (k === 'delete' && (() => remove()) || k === 'escape' && (() => select(null)) || arrow && selection.size && (() => move(arrow[0] * (e.shiftKey ? 10 : 1), arrow[1] * (e.shiftKey ? 10 : 1))));
        if (run) { e.preventDefault(); e.stopPropagation(); attempt(run); }
      });
    }

    // ---- panels
    const crop = (e, s, checked) => {
      const c = h('canvas.checker.pixel'), sheet = sheetOf(e);
      const paint = () => {
        const img = image(picUrl(sheet), paint), r = source(e, s, checked);
        c.width = Math.max(1, r.w); c.height = Math.max(1, r.h);
        if (img) c.getContext('2d').drawImage(img, r.x, r.y, r.w, r.h, 0, 0, r.w, r.h);
      };
      if (sheet) paint();
      return c;
    };
    async function replace(e, s, checked) {
      const r = source(e, s, checked);
      await replaceRegion({ path: sheetOf(e), ...r });
    }
    async function choosePlace(e, checked) {
      const r = source(e, 0, checked), got = await chooseRect(sheetOf(e), r, false);
      if (!got) return;
      const on_ = e.table === 'checks' && checked;
      await change([[e.key, { [on_ ? 'srcX2' : 'srcX']: got.x, [on_ ? 'srcY2' : 'srcY']: got.y, ...got.w !== r.w && { w: got.w }, ...got.h !== r.h && { h: got.h } }]], `Picture of ${what([e])}`);
    }
    function drawParts() {
      const top = parts.scrollTop, line = (e, tab) => h(`button.uiw-line${selection.has(e.key) ? '.on' : ''}${tab ? '.tab' : ''}`, { type: 'button', onclick: ev => { select(e.key, ev.ctrlKey || ev.shiftKey); parts.focus({ preventScroll: true }); }, oncontextmenu: () => { if (!selection.has(e.key)) select(e.key); } },
        h('span', {}, labelOf(e)), !['window', 'labels', 'inputs'].includes(e.table) && !hasPicture(e, w()) && h('span.muted', {}, e.v.w > 0 ? 'click area' : 'hidden'), hasPicture(e, w()) && e.table !== 'window' && sheetOf(e) && crop(e, 0, false));
      clear(parts, line(element('window:0')), Object.keys(NAMES).filter(t => doc[t].length).map(t => [h('div.uiw-group', {}, `${LISTS[t]} (${doc[t].length})`),
        t !== 'groups' ? doc[t].map((_, i) => line(element(keyOf(t, i)))) : doc.groups.map((g, i) => [doc.groups.length > 1 && h('div.uiw-line.muted', {}, g.label), g.values.tabs.map((_, k) => line(element(keyOf('groups', i, k)), true))])]));
      parts.scrollTop = top;
    }
    function drawProps() {
      const es = chosen();
      form?.dispose?.(); form = null;
      if (!es.length) return clear(props, h('p.muted', {}, 'Click an element in the preview or in the list. Drag it to move it, drag its corner to resize it. The arrow keys move it by one pixel, with Shift by ten.'));
      if (es.length > 1) return clear(props, h('h3', {}, `${es.length} elements`), h('p.muted', {}, 'Drag them or use the arrow keys to move them together.'));
      const [e] = es, sheet = sheetOf(e), picture = !['labels', 'inputs'].includes(e.table);
      const body = [h('h3', {}, labelOf(e), e.tab !== undefined && h('span.muted', {}, ` of ${e.r.label.toLowerCase()}`))];
      if (picture) {
        const key = sheetKey(e), options = [...new Set([sheet, ...sheets].filter(Boolean))];
        const select_ = h('select', { 'aria-label': 'Sheet', style: { width: '100%' }, onchange: ev => setSheet(key, ev.target.value) }, h('option', { value: '', selected: !sheet }, 'None known'), options.map(s => h('option', { value: s, selected: s.toLowerCase() === sheet?.toLowerCase() }, s.replace(/^picdata\/|\.dat$/gi, ''))));
        const shot = (label, s, checked) => h('figure', {}, h('figcaption.muted', {}, label), crop(e, s, checked), h('button', { type: 'button', onclick: () => attempt(() => replace(e, s, checked)) }, 'Replace…'));
        body.push(h('div.col', {}, h('label.col', { style: { gap: '2px' } }, h('span.muted', {}, 'Drawn from'), select_),
          sheet && isGuess(e) && h('p.muted', {}, 'Found by comparing the pictures. If the preview looks wrong, choose another one. This only changes the preview.'),
          own[path]?.[key] && h('div', {}, h('button.quiet', { type: 'button', onclick: () => setSheet(key, null) }, 'Forget my choice')),
          !hasPicture(e, w()) && h('p.muted', {}, 'This element has no picture of its own, it only reacts to the mouse.'),
          sheet && h('div.row', {}, h('button', { type: 'button', onclick: () => attempt(() => choosePlace(e, false)) }, 'Choose on the sheet…'), e.table === 'checks' && h('button', { type: 'button', onclick: () => attempt(() => choosePlace(e, true)) }, 'Choose for "on"…'),
            h('a', { href: `#/assets/${sheet.replace(/^picdata\//i, '')}@${Object.values(source(e, 0, false)).join(',')}` }, 'Open the sheet')),
          sheet && hasPicture(e, w()) && h('div.uiw-states', {}, e.table === 'window' ? shot('Background', 0) : e.table === 'checks' ? [...STATES.map((t, i) => shot(`Off, ${t.toLowerCase()}`, i, false)), ...STATES.map((t, i) => shot(`On, ${t.toLowerCase()}`, i, true))] : STATES.map((t, i) => shot(e.tab !== undefined && i === 2 ? 'Selected' : t, i)))));
      }
      if (e.tab === undefined) body.push(form = recordForm({ path, table: e.table, index: e.index }));
      else {
        const cols = doc.tabColumns;
        body.push(h('div.form', {}, h('div.fields', {}, h('label.field', {}, h('span', {}, 'Selected at first'), h('input', { type: 'checkbox', checked: e.r.values.selected === e.tab, onchange: ev => attempt(() => setValues(path, 'groups', e.index, { selected: ev.target.checked ? e.tab : 0 }, 'Selected tab')) })),
          cols.map(c => h('label.field', {}, h('span', { title: c.help }, c.label), valueInput(c, e.v[c.name], v => attempt(() => change([[e.key, { [c.name]: v }]], `${labelOf(e)}: ${c.label}`))))))));
      }
      const top = props.scrollTop;
      clear(props, body);
      form?.ready.then(() => { props.scrollTop = top; });
    }
    function drawHead() {
      const info = list.find(x => x.path === path);
      const states = h('select', { 'aria-label': 'State of the buttons', onchange: e => { state = +e.target.value; draw(); } }, STATES.map((t, i) => h('option', { value: i, selected: i === state }, t)));
      const zooms = h('select', { 'aria-label': 'Zoom', onchange: e => { zoom = +e.target.value; store.set('wkem-ui-zoom', zoom); draw(); } }, ZOOMS.map(z => h('option', { value: z, selected: z === zoom }, `${z * 100}%`)));
      clear(head, h('h2', { title: path }, doc.title), info?.same && h('span.muted', {}, short(path)), !doc.used && h('span.chip.warn', { title: 'The client has no code which opens this file' }, 'Not used by the game'), h('span.spacer'),
        h('button', { type: 'button', onclick: addMenu }, 'Add…'), h('label.row', { style: { gap: '4px' }, title: 'Also shows texts and places which only react to the mouse' }, h('input', { type: 'checkbox', checked: frames, onchange: e => { frames = e.target.checked; draw(); } }), 'Texts and areas'), states, zooms,
        h('a', { href: `#/files/${path}` }, 'Raw file'));
    }
    const drawAll = () => { if (!doc) return; for (const k of selection) if (!element(k)) selection.delete(k); drawHead(); drawParts(); drawProps(); draw(); };
    async function load() {
      const mine = ++turn, d = await get('layout', { path });
      if (mine !== turn) return false;
      doc = d;
      return true;
    }
    async function open(name) {
      const p = name && list.find(x => short(x.path).toLowerCase() === name.toLowerCase())?.path;
      path = p ?? null; selection = new Set(); hover = null; doc = null;
      drawList();
      names.querySelector('.on')?.scrollIntoView({ block: 'nearest' });
      if (!p) return clear(main, h('p.empty', {}, name ? `There is no window "${name}".` : 'Choose a window on the left. You can move and resize its buttons and texts, and replace their pictures.'));
      try { if (!await load()) return; } catch (e) { return clear(main, h('p.empty.danger', {}, e.message)); }
      clear(main, h('div.uiw', {}, h('div.uiw-mid', {}, head, stage), h('div.uiw-side', {}, parts, props)));
      stage.scrollTo(0, 0);
      drawAll();
    }
    const stopChange = on('change', () => { if (path) load().then(ok => ok && drawAll()).catch(() => {}); });
    [list, sheets] = await Promise.all([get('layouts'), get('layoutsheets')]);
    await open(params.map(decodeURIComponent).join('/'));
    return { update: p => open(p.map(decodeURIComponent).join('/')), dispose: () => { stopChange(); form?.dispose?.(); } };
  },
};
