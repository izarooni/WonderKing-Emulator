// A list of records with selection, keyboard, cut, copy, paste, duplicate, add and delete. Rows are drawn only while visible.
import { edit, get, on } from './api.js';
import { attempt, clear, debounce, h, menu, toast } from './ui.js';
import { clearCut, copyRecords, cutState, hexOf, pasteRecords } from './clipboard.js';

/**
 * recordGrid({
 *   path, table,            the records shown
 *   format,                 id of the format, needed for the clipboard (from /api/doc)
 *   columns: [{ name, label, width, num, render(value, row) }],   key and label are always shown; default none
 *   keyLabel, nameLabel, filter(row), search (true), readonly, toolbar: [Node],
 *   onopen(row), onselect(rows),       a row was opened (click or Enter) / the selection changed
 *   prepare(records, 'paste'|'duplicate'|'add'),   change records before they are inserted, e.g. a free id: return [{ hex, values }]
 *   icon(row),              element in front of the name
 *   confirmDelete(rows),    return false to stop
 * }) -> element with .reload(), .open(indexOrRow), .selection(), .rows
 */
export function recordGrid(o) {
  const H = 30, cols = o.columns ?? [];
  let rows = [], shown = [], sel = new Set(), cur = -1, anchor = -1;
  const template = ['56px', o.icon && '30px', 'minmax(90px, 1fr)', ...cols.map(c => c.width ?? '90px')].filter(Boolean).join(' ');
  const inner = h('div', { style: { position: 'relative' } });
  const head = cols.length ? h('div.line.head', { style: { gridTemplateColumns: template, position: 'sticky' } }, h('span', {}, o.keyLabel ?? 'Id'), o.icon && h('span'), h('span', {}, o.nameLabel ?? 'Name'), cols.map(c => h('span', { class: c.num ? 'num' : '' }, c.label ?? c.name))) : null;
  const body = h('div.body', { onscroll: () => draw() }, head, inner);
  const search = h('input.grow', { type: 'search', placeholder: 'Name or id', 'aria-label': 'Filter', oninput: debounce(() => filter(), 80) });
  const count = h('span.muted');
  const b = (label, title, run) => h('button.quiet', { type: 'button', title, onclick: () => attempt(run) }, label);
  const tools = o.readonly ? [] : [b('Add', 'Add a blank record', add), b('Duplicate', 'Ctrl+D', duplicate), b('Delete', 'Del', remove)];
  const root = h('div.grid', { tabIndex: 0, onkeydown: key }, h('div.bar', {}, o.search !== false && search, count, tools, o.toolbar), body);
  const selected = () => [...sel].sort((x, y) => x - y).map(i => rows.find(r => r.index === i)).filter(Boolean);

  async function reload() {
    const r = await get('rows', { path: o.path, table: o.table, cols: cols.map(c => c.name).join(',') || undefined });
    rows = r.rows;
    sel = new Set([...sel].filter(i => rows.some(x => x.index === i)));
    filter();
  }
  function filter() {
    const q = search.value.trim().toLowerCase();
    shown = rows.filter(r => (!q || String(r.key) === q || r.label.toLowerCase().includes(q)) && (!o.filter || o.filter(r)));
    count.textContent = shown.length === rows.length ? `${rows.length}` : `${shown.length} of ${rows.length}`;
    inner.style.height = `${shown.length * H}px`;
    draw();
  }
  function draw() {
    const from = Math.max(0, Math.floor(body.scrollTop / H) - 5), to = Math.min(shown.length, from + Math.ceil((body.clientHeight || 600) / H) + 12);
    const cut = cutState(), isCut = cut && cut.path === o.path && cut.table === o.table ? new Set(cut.indexes) : new Set();
    clear(inner, shown.length ? shown.slice(from, to).map((r, i) => h('div.line', {
      class: `${sel.has(r.index) ? 'sel' : ''} ${r.index === cur ? 'cur' : ''} ${isCut.has(r.index) ? 'cut' : ''}`, style: { gridTemplateColumns: template, top: `${(from + i) * H}px` },
      onclick: e => click(e, r), oncontextmenu: e => context(e, r),
    }, h('span.key', {}, String(r.key)), o.icon && h('span', {}, o.icon(r)), h('span', { title: r.label }, r.label || h('span.muted', {}, 'no name')), cols.map(c => h('span', { class: c.num ? 'num' : '' }, c.render ? c.render(r.values[c.name], r) : String(r.values[c.name] ?? '')))))
      : h('p.empty', {}, rows.length ? 'Nothing matches the filter.' : 'No records.'));
  }
  function select(r, { toggle, range, open = true } = {}) {
    if (range && anchor >= 0) {
      const a = shown.findIndex(x => x.index === anchor), z = shown.indexOf(r);
      sel = new Set(shown.slice(Math.min(a, z), Math.max(a, z) + 1).map(x => x.index));
    } else if (toggle) { sel.has(r.index) ? sel.delete(r.index) : sel.add(r.index); anchor = r.index; }
    else { sel = new Set([r.index]); anchor = r.index; }
    cur = r.index;
    draw();
    o.onselect?.(selected());
    if (open && !toggle && !range) o.onopen?.(r);
  }
  const click = (e, r) => { root.focus({ preventScroll: true }); select(r, { toggle: e.ctrlKey || e.metaKey, range: e.shiftKey }); };
  function context(e, r) {
    if (!sel.has(r.index)) select(r);
    menu(e, [{ label: 'Copy', key: 'Ctrl+C', run: () => copy(false) }, ...(o.readonly ? [] : [{ label: 'Cut', key: 'Ctrl+X', run: () => copy(true) }, { label: 'Paste after', key: 'Ctrl+V', run: paste }, null,
      { label: 'Duplicate', key: 'Ctrl+D', run: duplicate }, { label: 'Add blank after', run: add }, null, { label: 'Delete', key: 'Del', danger: true, run: remove }]), ...(o.menu?.(r, selected()) ?? [])]);
  }
  const after = () => sel.size ? Math.max(...sel) + 1 : undefined;
  async function copy(cut) {
    const s = selected();
    if (!s.length) return;
    await copyRecords({ path: o.path, format: o.format, table: o.table, cut, indexes: s.map(x => x.index), records: await hexOf(o.path, o.table, s.map(x => x.index)) });
    draw();
    toast(`${s.length === 1 ? s[0].label || 'Record' : `${s.length} records`} ${cut ? 'cut. Paste to move' : 'copied'}`);
  }
  async function show(indexes) {
    if (!indexes?.length) return;
    await reload();
    sel = new Set(indexes);
    cur = anchor = indexes[0];
    const at = shown.findIndex(r => r.index === cur);
    if (at < 0 && search.value) { search.value = ''; filter(); }
    scrollTo(cur);
    const r = rows.find(x => x.index === cur);
    if (r) o.onopen?.(r);
  }
  async function paste() { await show(await pasteRecords({ path: o.path, format: o.format, table: o.table, index: after(), prepare: o.prepare && (r => o.prepare(r, 'paste')) })); }
  async function insert(records, why, label) {
    if (o.prepare) records = await o.prepare(records, why);
    if (records) await show(await edit(o.path, { op: 'insert', table: o.table, index: after(), records }, label));
  }
  async function duplicate() {
    const s = selected();
    if (!s.length) throw new Error('Select a record first');
    await insert((await hexOf(o.path, o.table, s.map(x => x.index))).map(r => ({ hex: r.hex })), 'duplicate', `Duplicate ${s.length === 1 ? s[0].label || 'record' : s.length + ' records'}`);
  }
  function add() { return insert([{}], 'add', 'Add record'); }
  async function remove() {
    const s = selected();
    if (!s.length || o.confirmDelete && await o.confirmDelete(s) === false) return;
    clearCut();
    const at = Math.min(...s.map(x => x.index)), text = s.length === 1 ? s[0].label || 'record' : `${s.length} records`;
    await edit(o.path, { op: 'delete', table: o.table, indexes: s.map(x => x.index) }, `Delete ${text}`);
    toast(`Deleted ${text}. Ctrl+Z brings it back.`);
    await reload();
    const next = rows[Math.min(at, rows.length - 1)];
    sel.clear();
    if (next) select(next); else o.onopen?.(null);
  }
  function scrollTo(index) {
    const at = shown.findIndex(r => r.index === index);
    if (at < 0) return;
    if (at * H < body.scrollTop || (at + 2) * H > body.scrollTop + body.clientHeight) body.scrollTop = Math.max(0, at * H - body.clientHeight / 2);
    draw();
  }
  function key(e) {
    if (e.target.matches('input, textarea, select')) { if (e.key === 'ArrowDown' && e.target === search) { e.preventDefault(); root.focus(); if (shown[0]) select(shown[0]); } return; }
    const k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey, run = fn => { e.preventDefault(); e.stopPropagation(); attempt(fn); };
    if (ctrl && k === 'c') { if (!getSelection().toString()) run(() => copy(false)); }
    else if (ctrl && k === 'a') run(() => { sel = new Set(shown.map(r => r.index)); draw(); o.onselect?.(selected()); });
    else if (k === 'arrowdown' || k === 'arrowup') run(() => {
      const at = shown.findIndex(r => r.index === cur), n = shown[Math.max(0, Math.min(shown.length - 1, at + (k === 'arrowdown' ? 1 : -1)))];
      if (n) { select(n, { range: e.shiftKey }); scrollTo(n.index); }
    });
    else if (k === 'escape') { clearCut(); draw(); }
    else if (o.readonly) return;
    else if (ctrl && k === 'x') run(() => copy(true));
    else if (ctrl && k === 'v') run(paste);
    else if (ctrl && k === 'd') run(duplicate);
    else if (k === 'delete') run(remove);
  }
  const off = on('change', () => { if (root.isConnected) reload().catch(() => {}); });
  const size = new ResizeObserver(() => draw());
  size.observe(body);
  root.dispose = () => { off(); size.disconnect(); };
  root.reload = reload;
  root.selection = selected;
  Object.defineProperty(root, 'rows', { get: () => rows });
  /** Selects a record by key without calling onopen */
  root.reveal = k => { const r = rows.find(x => String(x.key) === String(k)); if (r) { if (!shown.includes(r)) { search.value = ''; filter(); } select(r, { open: false }); scrollTo(r.index); } return r; };
  root.ready = attempt(reload);
  return root;
}

/** The lowest positive whole number no record uses as its key */
export async function freeKeys(path, table, n = 1, from = 1) {
  const used = new Set((await get('rows', { path, table })).rows.map(r => +r.key)), out = [];
  for (let i = from; out.length < n; i++) if (!used.has(i)) out.push(i);
  return out;
}
