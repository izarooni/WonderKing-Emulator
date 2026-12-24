// Spreadsheet for values that a skill has once per level: levels are rows, properties are columns.
import { get, nameOf, on, setValues } from './api.js';
import { attempt, clear, dialog, h, menu, toast } from './ui.js';
import { optionsOf } from './form.js';

const CSS = `
.levels { overflow: auto; max-height: 70vh; border: 1px solid var(--line); border-radius: 6px; background: var(--raised); }
.levels table { border-collapse: separate; border-spacing: 0; }
.levels th { position: sticky; background: var(--panel); font-weight: 500; font-size: 12px; padding: 3px 6px; border-right: 1px solid var(--line); border-bottom: 1px solid var(--line); text-align: right; vertical-align: bottom; z-index: 1; }
.levels thead tr:first-child th { top: 0; height: 24px; text-align: left; color: var(--muted); white-space: nowrap; overflow: hidden; max-width: 0; }
.levels thead tr:last-child th { top: 24px; cursor: pointer; min-width: 74px; max-width: 110px; }
.levels thead tr:last-child th:hover { color: var(--accent); }
.levels tbody th { left: 0; min-width: 44px; } .levels thead th.corner { left: 0; z-index: 2; }
.levels td { padding: 0; border-right: 1px solid var(--line); border-bottom: 1px solid var(--line); }
.levels td input { width: 100%; min-width: 74px; min-height: 26px; border: 0; border-radius: 0; background: none; text-align: right; font-variant-numeric: tabular-nums; }
.levels td.in { background: var(--accent-bg); } .levels td.zero input { color: var(--muted); } .levels tr.over { opacity: .55; }
.levels td input:focus { outline: 2px solid var(--accent); outline-offset: -2px; }`;

/**
 * levelTable({ path, table, index, levels: 50 }) -> element with dispose(). Shows the fields of the group 'Levels' that have a value.
 * Paste takes tab separated cells from a spreadsheet, Ctrl+D fills down, Shift selects a range.
 */
export function levelTable({ path, table, index, levels = 50 }) {
  const box = h('div.levels', { onpaste: paste, oncopy: copy, onkeydown: key, onpointerdown: point, onfocusin: focus }), info = h('span.muted');
  const allRows = h('input', { type: 'checkbox', onchange: () => draw() });
  const root = h('div.col', {}, h('style', {}, CSS), h('div.row', {},
    h('button', { type: 'button', onclick: () => attempt(addColumn) }, 'Add column…'),
    h('button', { type: 'button', title: 'Ctrl+D. The first value of the selection goes into the levels below', onclick: () => attempt(fillDown) }, 'Fill down'),
    h('button', { type: 'button', title: 'Even steps from the first to the last value of the selection', onclick: () => attempt(fillSteps) }, 'Fill steps'),
    h('label.row', { style: { gap: '6px' } }, allRows, `All ${levels} levels`), info), box);
  let row = null, cols = [], rows = 0, range = null; // range: { r, c } where it began, { r2, c2 } where it ends
  const extra = new Set();

  const cell = (r, c) => box.querySelector(`tbody tr:nth-child(${r + 1}) td:nth-child(${c + 2}) input`);
  const area = () => range && { top: Math.min(range.r, range.r2), bottom: Math.max(range.r, range.r2), left: Math.min(range.c, range.c2), right: Math.max(range.c, range.c2) };
  const where = el => { const i = el.closest?.('td')?.querySelector('input'); return i ? { r: +i.dataset.r, c: +i.dataset.c } : null; };
  const levelFields = () => row.fields.filter(f => f.group === 'Levels' && f.array);

  async function load() { row = await get('row', { path, table, index }); draw(); }
  function draw() {
    const active = box.contains(document.activeElement) && where(document.activeElement), v = row.values, max = v.maxLevel ?? levels;
    for (const f of levelFields()) if (v[f.name].some(Boolean)) extra.add(f.name);
    cols = levelFields().filter(f => extra.has(f.name));
    const last = Math.max(0, ...cols.map(f => v[f.name].findLastIndex(Boolean) + 1));
    rows = allRows.checked ? levels : Math.max(1, max, last);
    if (range && (range.r2 >= rows || range.c2 >= cols.length || range.r >= rows || range.c >= cols.length)) range = null;
    const parts = [];
    for (const f of cols) parts.at(-1)?.name === f.part ? parts.at(-1).n++ : parts.push({ name: f.part, n: 1 });
    const scroll = [box.scrollLeft, box.scrollTop];
    clear(box, cols.length ? h('table', {}, h('thead', {}, h('tr', {}, h('th.corner'), parts.map(p => h('th', { colSpan: p.n, title: p.name }, p.name))),
      h('tr', {}, h('th.corner', {}, 'Level'), cols.map((f, c) => h('th', { title: f.help ?? '', onclick: e => { select(0, c, rows - 1, c); refocus(0, c); columnMenu(e, f, c); } }, f.label)))),
    h('tbody', {}, Array.from({ length: rows }, (_, r) => h('tr', { class: r >= max ? 'over' : '', title: r >= max ? 'Above the highest level' : '' }, h('th', {}, String(r + 1)), cols.map((f, c) => {
      const x = v[f.name][r];
      return h('td', { class: x ? '' : 'zero' }, h('input', { type: 'text', inputMode: 'decimal', value: x, dataset: { r, c }, title: meaning(f, x), 'aria-label': `${f.label}, level ${r + 1}`, onchange: e => attempt(() => put([[r, c, e.target.value]], f.label)) }));
    }))))) : h('p.empty', {}, 'No value depends on the level. Add a column to begin.'));
    [box.scrollLeft, box.scrollTop] = scroll;
    info.textContent = max ? `Highest level ${max}` : '';
    if (active) refocus(Math.min(active.r, rows - 1), Math.min(active.c, cols.length - 1));
    paint();
  }
  const meaning = (f, x) => f.ref && x ? nameOf(f.ref, x) || 'unknown id' : f.enum ? Object.fromEntries(optionsOf(f.enum))[x] ?? '' : f.flag ? (x ? 'Yes' : 'No') : '';
  function paint() {
    const a = area();
    for (const td of box.querySelectorAll('td')) { const p = where(td); td.classList.toggle('in', !!a && (a.top !== a.bottom || a.left !== a.right) && p.r >= a.top && p.r <= a.bottom && p.c >= a.left && p.c <= a.right); }
  }
  function select(r, c, r2 = r, c2 = c) { range = { r, c, r2, c2 }; paint(); }
  let quiet = false; // focus that is put back doesn't change the selection
  function focus(e) { const p = where(e.target); if (p && !quiet) select(p.r, p.c); e.target.select?.(); }
  function refocus(r, c) { quiet = true; try { cell(r, c)?.focus({ preventScroll: true }); } finally { quiet = false; } }
  function point(e) {
    const p = where(e.target);
    if (!p || e.button) return;
    if (e.shiftKey && range) { e.preventDefault(); select(range.r, range.c, p.r, p.c); return; }
    select(p.r, p.c);
    const move = ev => { const q = where(document.elementFromPoint(ev.clientX, ev.clientY) ?? box); if (q && (q.r !== range?.r2 || q.c !== range?.c2)) { getSelection().removeAllRanges(); select(p.r, p.c, q.r, q.c); } };
    addEventListener('pointermove', move);
    addEventListener('pointerup', () => removeEventListener('pointermove', move), { once: true });
  }
  const reach = p => { const a = area(); if (!a || p.r < a.top || p.r > a.bottom || p.c < a.left || p.c > a.right) select(p.r, p.c); };
  function key(e) {
    const p = where(e.target), k = e.key;
    if (!p) return;
    reach(p);
    if ((e.ctrlKey || e.metaKey) && k.toLowerCase() === 'd') { e.preventDefault(); e.stopPropagation(); return void attempt(async () => { await commit(e.target); await fillDown(); }); }
    if (k === 'Delete' && area() && (area().top !== area().bottom || area().left !== area().right)) { e.preventDefault(); return void attempt(() => fillArea(() => 0, 'clear')); }
    const step = { ArrowDown: [1, 0], ArrowUp: [-1, 0], Enter: [e.shiftKey ? -1 : 1, 0] }[k] ?? (e.shiftKey ? { ArrowLeft: [0, -1], ArrowRight: [0, 1] }[k] : null);
    if (!step) return;
    e.preventDefault();
    if (e.shiftKey && k !== 'Enter') { const a = range; return select(a.r, a.c, Math.max(0, Math.min(rows - 1, a.r2 + step[0])), Math.max(0, Math.min(cols.length - 1, a.c2 + step[1]))); }
    cell(Math.max(0, Math.min(rows - 1, p.r + step[0])), p.c)?.focus();
  }
  /** Stages a value that was typed but not left yet */
  const commit = async input => { const p = where(input); if (p && input.value !== String(row.values[cols[p.c].name][p.r])) await put([[p.r, p.c, input.value]], cols[p.c].label); };

  /** cells: [[level index, column index, text or number]]. One undo step */
  async function put(cells, what) {
    const next = {};
    for (const [r, c, text] of cells) {
      const f = cols[c];
      if (!f || r >= levels) continue;
      // spreadsheets write 1,5 or 1 000 or 15 % depending on their language
      let s = String(text).trim().replace(/[\s\u00a0%]/g, '');
      if (/,/.test(s)) s = /^-?\d{1,3}(,\d{3})+(\.\d+)?$/.test(s) ? s.replace(/,/g, '') : s.replace(',', '.');
      const n = s === '' ? 0 : Number(s);
      if (!Number.isFinite(n)) { draw(); throw new Error(`${f.label}, level ${r + 1}: "${text}" is not a number`); }
      (next[f.name] ??= row.values[f.name].slice())[r] = n;
    }
    const changed = Object.fromEntries(Object.entries(next).filter(([k, a]) => a.some((x, i) => x !== row.values[k][i])));
    if (!Object.keys(changed).length) return draw();
    try { await setValues(path, table, index, changed, `${row.label}: ${what}`); await load(); } catch (e) { draw(); throw e; }
  }
  function fillArea(value, what) {
    const a = area(), out = [];
    for (let c = a.left; c <= a.right; c++) for (let r = a.top; r <= a.bottom; r++) out.push([r, c, value(r, c, a)]);
    return put(out, what);
  }
  const need = () => { const a = area(); if (!a) throw new Error('Choose a cell first'); return a; };
  function fillDown() {
    const a = need();
    if (a.top === a.bottom) range = { r: a.top, c: a.left, r2: rows - 1, c2: a.right }; // one row: everything below it
    return fillArea((r, c, b) => row.values[cols[c].name][b.top], 'fill down');
  }
  function fillSteps() {
    const a = need();
    if (a.bottom - a.top < 2) throw new Error('Select the first to the last level of a column, with Shift or by dragging');
    return fillArea((r, c, b) => {
      const v = row.values[cols[c].name], from = v[b.top], to = v[b.bottom], x = from + (to - from) * (r - b.top) / (b.bottom - b.top);
      return cols[c].type === 'f32' ? Math.round(x * 1000) / 1000 : Math.round(x);
    }, 'fill steps');
  }
  function paste(e) {
    const p = where(e.target), text = e.clipboardData.getData('text/plain').replace(/\r\n?/g, '\n').replace(/\n$/, '');
    if (!p || !/[\t\n]/.test(text)) return;
    e.preventDefault();
    reach(p);
    attempt(async () => {
      const a = area(), lines = text.split('\n').map(l => l.split('\t')), out = [], width = Math.max(...lines.map(l => l.length));
      if (a.top + lines.length > levels) throw new Error(`${lines.length} rows don't fit below level ${a.top + 1}, there are ${levels} levels`);
      if (a.left + width > cols.length) throw new Error(`${width} columns don't fit here, ${cols.length - a.left} are left. Add the missing columns first.`);
      lines.forEach((l, r) => l.forEach((t, c) => out.push([a.top + r, a.left + c, t])));
      await put(out, 'paste');
      range = { r: a.top, c: a.left, r2: Math.min(rows, a.top + lines.length) - 1, c2: a.left + width - 1 };
      paint();
      toast(`Pasted ${lines.length} × ${width} cells`);
    });
  }
  function copy(e) {
    const a = area();
    if (!a || a.top === a.bottom && a.left === a.right) return;
    e.preventDefault();
    const lines = [];
    for (let r = a.top; r <= a.bottom; r++) lines.push(cols.slice(a.left, a.right + 1).map(f => row.values[f.name][r]).join('\t'));
    e.clipboardData.setData('text/plain', lines.join('\n'));
    toast(`Copied ${lines.length} × ${a.right - a.left + 1} cells`);
  }
  function columnMenu(e, f, c) {
    menu(e, [{ label: 'Fill down from level 1', run: () => { select(0, c, rows - 1, c); return fillDown(); } }, { label: 'Even steps from first to last', run: () => { select(0, c, rows - 1, c); return fillSteps(); } }, null,
      { label: 'Remove column', danger: true, run: async () => { extra.delete(f.name); const zero = Array(levels).fill(0); if (row.values[f.name].some(Boolean)) { await setValues(path, table, index, { [f.name]: zero }, `${row.label}: remove ${f.label}`); await load(); } else draw(); } }]);
  }
  async function addColumn() {
    const free = levelFields().filter(f => !extra.has(f.name)), chosen = new Set(), all = h('input', { type: 'checkbox', onchange: () => list() }), body = h('div.scroll', { style: { maxHeight: '55vh' } });
    const list = () => clear(body, [...Map.groupBy(free.filter(f => all.checked || !f.hidden), f => f.part)].map(([part, fs]) => h('div', { style: { marginBottom: '10px' } }, h('h4', {}, part),
      h('div', { style: { display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(190px, 1fr))' } }, fs.map(f => h('label.row', { style: { gap: '6px' }, title: f.help }, h('input', { type: 'checkbox', checked: chosen.has(f.name), onchange: ev => ev.target.checked ? chosen.add(f.name) : chosen.delete(f.name) }), f.label))))));
    list();
    if (await dialog({ title: 'Add columns', width: 660, body: h('div.col', {}, body, h('label.row', { style: { gap: '6px' } }, all, 'Also those with an unknown meaning')), buttons: [{ label: 'Cancel', value: false }, { label: 'Add', primary: true, value: true }] })) {
      chosen.forEach(n => extra.add(n));
      range = null; // the columns move
      draw();
    }
  }
  const off = on('change', () => { if (root.isConnected) load().catch(() => clear(box, h('p.empty', {}, 'This record no longer exists.'))); });
  root.dispose = off;
  root.ready = attempt(load);
  return root;
}
