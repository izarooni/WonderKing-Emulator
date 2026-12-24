// Every file: known formats as tables, everything else in the hex editor.
import { get, on, picUrl, post, qs } from '../core/api.js';
import { attempt, chooseFiles, clear, confirm, debounce, formatBytes, h, menu, prompt, toast } from '../core/ui.js';
import { recordGrid } from '../core/grid.js';
import { recordForm } from '../core/form.js';
import { hexEditor } from '../core/hex.js';

const url = p => `#/files/${p.split('/').map(encodeURIComponent).join('/')}`;
let filterText = '', filterCategory = '', copied = null; // kept while moving between views

export default {
  id: 'files', title: 'All files', order: 300,
  async mount(el, params) {
    const H = 30;
    let files = [], shown = [], path = '', sel = new Set(), anchor = null, tab = null, detail = null;
    const inner = h('div', { style: { position: 'relative' } }), body = h('div.body', { onscroll: () => draw() }, inner), count = h('span.muted');
    const search = h('input.grow', { type: 'search', placeholder: 'File name', value: filterText, 'aria-label': 'Filter files', oninput: debounce(() => { filterText = search.value; filter(); }, 80) });
    const category = h('select', { 'aria-label': 'Kind of file', onchange: () => { filterCategory = category.value; filter(); } });
    const list = h('div.grid', { tabIndex: 0, onkeydown: key }, h('div.bar', {}, search, category, count, h('button.quiet', { type: 'button', onclick: () => attempt(addFiles) }, 'Add files…')), body);
    const main = h('section.main', { style: { display: 'flex', flexDirection: 'column' } });
    const root = h('div.split', { ondragover: e => e.preventDefault(), ondrop: e => { e.preventDefault(); attempt(() => upload([...e.dataTransfer.files])); } }, h('aside.side', {}, list), main);
    el.append(root);

    async function load() {
      files = await get('files');
      const cats = [...new Set(files.map(f => f.category ?? 'Unknown format'))].sort();
      clear(category, h('option', { value: '' }, 'All kinds'), cats.map(c => h('option', { value: c, selected: c === filterCategory }, c)));
      sel = new Set([...sel].filter(p => files.some(f => f.path === p)));
      filter();
    }
    function filter() {
      const words = filterText.toLowerCase().split(/\s+/).filter(Boolean);
      shown = files.filter(f => (!filterCategory || (f.category ?? 'Unknown format') === filterCategory) && words.every(w => f.path.toLowerCase().includes(w) || f.title?.toLowerCase().includes(w)));
      count.textContent = String(shown.length);
      inner.style.height = `${shown.length * H}px`;
      draw();
    }
    function draw() {
      const from = Math.max(0, Math.floor(body.scrollTop / H) - 5), to = from + Math.ceil((body.clientHeight || 600) / H) + 12;
      clear(inner, shown.length ? shown.slice(from, to).map((f, i) => h('div.line', { class: `${sel.has(f.path) ? 'sel' : ''} ${f.path === path ? 'cur' : ''}`, title: `${f.path}${f.title ? `\n${f.title}` : ''}`, style: { gridTemplateColumns: 'minmax(0,1fr) 62px', top: `${(from + i) * H}px` },
        onclick: e => click(e, f), oncontextmenu: e => context(e, f) },
      h('span', { style: { direction: 'rtl', textAlign: 'left' } }, h('bdi', {}, f.path.replace(/^value\//, '')), f.dirty && h('span', { style: { color: 'var(--accent)' } }, '• ')), h('span.num.muted', {}, formatBytes(f.size)))) : h('p.empty', {}, 'No file matches.'));
    }
    const picked = () => sel.size ? [...sel] : path ? [path] : [];
    function click(e, f) {
      list.focus({ preventScroll: true });
      if (e.shiftKey && anchor) { const a = shown.findIndex(x => x.path === anchor), z = shown.indexOf(f); sel = new Set(shown.slice(Math.min(a, z), Math.max(a, z) + 1).map(x => x.path)); return draw(); }
      anchor = f.path;
      if (e.ctrlKey || e.metaKey) { sel.has(f.path) ? sel.delete(f.path) : sel.add(f.path); return draw(); }
      sel = new Set([f.path]);
      location.hash = url(f.path);
      draw();
    }
    function context(e, f) {
      if (!sel.has(f.path)) { sel = new Set([f.path]); anchor = f.path; draw(); }
      const one = sel.size === 1;
      menu(e, [{ label: 'Open', run: () => { location.hash = url(f.path); }, disabled: !one }, { label: 'Open in hex editor', disabled: !one, run: () => { tab = 'hex'; path === f.path ? show(path, true) : location.hash = url(f.path); } }, null,
        { label: 'Copy', key: 'Ctrl+C', run: () => copy(false) }, { label: 'Cut', key: 'Ctrl+X', run: () => copy(true) }, { label: 'Paste', key: 'Ctrl+V', disabled: !copied, run: paste }, null,
        { label: 'Download', run: download }, { label: 'Replace…', disabled: !one, run: () => replace(f.path) }, { label: 'Rename…', key: 'F2', disabled: !one, run: () => rename(f.path) }, { label: 'Duplicate…', disabled: !one, run: () => duplicate(f.path) }, null,
        { label: 'Delete', key: 'Del', danger: true, run: remove }]);
    }
    function copy(cut) { copied = { paths: picked(), cut }; toast(`${copied.paths.length === 1 ? copied.paths[0] : copied.paths.length + ' files'} ${cut ? 'cut' : 'copied'}`); }
    /** Pasted files need a new name or another folder: the folder of the file that is selected now */
    async function paste() {
      if (!copied) throw new Error('No file has been copied yet');
      const folder = (picked()[0] ?? copied.paths[0]).replace(/[^/]*$/, '');
      for (const p of copied.paths) {
        const name = p.split('/').pop(), taken = files.some(f => f.path.toLowerCase() === (folder + name).toLowerCase());
        const to = taken ? await prompt(`Paste ${name}`, folder + free(folder, name), { hint: 'A file with this name exists here. Choose another name.', label: 'Paste' }) : folder + name;
        if (to) await post('file', { op: copied.cut ? 'rename' : 'copy', paths: [p], to });
      }
      if (copied.cut) copied = null;
    }
    /** name_12.dat -> the next number which isn't used */
    function free(folder, name) {
      const m = /^(.*?)(\d+)(\D*)$/.exec(name), used = new Set(files.map(f => f.path.toLowerCase()));
      if (!m) return name.replace(/(\.[^.]*)?$/, x => `_copy${x}`);
      let n = +m[2];
      while (used.has(`${folder}${m[1]}${n}${m[3]}`.toLowerCase())) n++;
      return `${m[1]}${n}${m[3]}`;
    }
    async function duplicate(p) {
      const folder = p.replace(/[^/]*$/, ''), to = await prompt('Duplicate file', folder + free(folder, p.split('/').pop()), { label: 'Duplicate' });
      if (to) { await post('file', { op: 'copy', paths: [p], to }); location.hash = url(to); }
    }
    async function rename(p) {
      const to = await prompt('Rename file', p, { label: 'Rename', hint: 'The game finds files by name. Numbers in a name are usually the id of a map or picture.' });
      if (to && to !== p) { await post('file', { op: 'rename', paths: [p], to }); location.hash = url(to); }
    }
    async function remove() {
      const all = picked();
      if (!all.length || !await confirm(all.length === 1 ? `Delete ${all[0]}?` : `Delete ${all.length} files?`, 'Undo brings it back. The file on disk goes when you save, after a backup was made.', 'Delete')) return;
      await post('file', { op: 'delete', paths: all });
      sel.clear();
      if (all.includes(path)) location.hash = '#/files';
    }
    function download() { for (const p of picked()) h('a', { href: `/api/raw?${qs({ path: p })}`, download: p.split('/').pop() }).click(); }
    const looksEncoded = b => { const u = new Uint8Array(b.slice(0, 1 << 16)); return u.reduce((n, x) => n + (x === 0xC5), 0) > u.length * 0.3; };
    async function send(p, file) {
      const b = await file.arrayBuffer(), enc = p.startsWith('value/') && looksEncoded(b) && await confirm(`${file.name} looks encoded`, 'Files in the value folder of the game are encoded, the server\'s are not. Decode it?', 'Decode', false);
      await post('raw', b, { path: p, decode: enc ? 1 : undefined });
    }
    async function replace(p) { const [f] = await chooseFiles(); if (f) { await send(p, f); toast(`Replaced ${p}`); } }
    const addFiles = async () => upload(await chooseFiles({ multiple: true }));
    async function upload(all) {
      if (!all.length) return;
      const folder = (path || 'value/').replace(/[^/]*$/, ''), to = await prompt(`Add ${all.length === 1 ? all[0].name : all.length + ' files'}`, folder, { label: 'Add', hint: 'Folder. Files with the same name are replaced.' });
      if (!to) return;
      for (const f of all) await send(`${to.replace(/\/*$/, '/')}${f.name}`, f);
      toast(`Added ${all.length} ${all.length === 1 ? 'file' : 'files'}`);
    }
    function key(e) {
      if (e.target.matches('input, select, button')) return;
      const k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey, run = fn => { e.preventDefault(); e.stopPropagation(); attempt(fn); };
      if (ctrl && k === 'c') run(() => copy(false)); else if (ctrl && k === 'x') run(() => copy(true)); else if (ctrl && k === 'v') run(paste);
      else if (ctrl && k === 'a') run(() => { sel = new Set(shown.map(f => f.path)); draw(); });
      else if (k === 'delete') run(remove); else if (k === 'f2' && path) run(() => rename(path));
      else if (k === 'arrowdown' || k === 'arrowup') run(() => { const f = shown[Math.max(0, Math.min(shown.length - 1, shown.findIndex(x => x.path === path) + (k === 'arrowdown' ? 1 : -1)))]; if (f) { sel = new Set([f.path]); anchor = f.path; location.hash = url(f.path); reveal(f.path); } });
    }
    function reveal(p) { const i = shown.findIndex(f => f.path === p); if (i >= 0 && (i * H < body.scrollTop || (i + 1) * H > body.scrollTop + body.clientHeight)) body.scrollTop = Math.max(0, i * H - body.clientHeight / 2); }

    // ---- right side
    function leave() { for (const x of main.querySelectorAll('*')) x.dispose?.(); }
    async function show(p, keepTab) {
      if (p !== path && !keepTab && tab !== 'hex') tab = null;
      path = p;
      draw();
      leave();
      if (!p) return void clear(main, h('p.empty', {}, 'Choose a file. Files with a known format open as tables, the others in the hex editor. Drop files anywhere here to add or replace them.'));
      const file = files.find(f => f.path.toLowerCase() === p.toLowerCase());
      if (!file) return void clear(main, h('p.empty', {}, `${p} doesn't exist.`));
      let doc = null, problem = '';
      if (file.format && file.format !== 'picture') try { doc = await get('doc', { path: p }); } catch (e) { problem = e.message; }
      if (path !== p) return;
      const tabs = [...(doc?.tables ?? []).map(t => [t.id, `${t.title}${t.single ? '' : ` (${t.count})`}`]), ...(file.format === 'picture' ? [['picture', 'Picture']] : []), ...(/\.mp3$/i.test(p) ? [['sound', 'Sound']] : []), ['hex', 'Hex']];
      if (!tabs.some(([id]) => id === tab)) tab = tabs[0][0];
      const area = h('div', { style: { flex: 1, minHeight: 0, display: 'flex', flexDirection: 'column' } });
      const b = (label, fn, cls = '') => h(`button${cls}`, { type: 'button', onclick: () => attempt(fn) }, label);
      clear(main, h('header.pad.row', {}, h('div.grow', {}, h('h2', {}, p.split('/').pop()), h('p.muted', {}, `${file.title ?? 'Unknown format'}, ${formatBytes(file.size)}, ${p.replace(/[^/]*$/, '')}`), problem && h('p.danger', {}, problem)),
        b('Download', () => { sel = new Set([p]); download(); }), b('Replace…', () => replace(p)), b('Duplicate…', () => duplicate(p)), b('Rename…', () => rename(p)), b('Delete', () => { sel = new Set([p]); return remove(); }, '.danger')),
      h('div.tabs', {}, tabs.map(([id, t]) => h('button', { type: 'button', class: id === tab ? 'on' : '', dataset: { table: id }, onclick: () => { tab = id; show(p, true); } }, t))), area);
      if (tab === 'hex') area.append(hexEditor(p));
      else if (tab === 'picture') area.append(h('div.scroll.pad.checker', {}, h('img.pixel', { src: picUrl(p), alt: p })));
      else if (tab === 'sound') area.append(h('div.pad', {}, h('audio', { controls: true, src: `/api/raw?${qs({ path: p })}` })));
      else table(area, p, doc, doc.tables.find(t => t.id === tab));
    }
    function table(area, p, doc, t) {
      if (t.single) return void area.append(h('div.scroll.pad', {}, t.help && h('p.muted', {}, t.help), recordForm({ path: p, table: t.id, index: 0, showUnknown: true })));
      detail = h('div.scroll.pad', {}, h('p.muted', {}, 'Select a record.'));
      const cols = (t.columns ?? []).filter(c => c !== t.label).slice(0, 5).map(name => { const f = t.fields?.find(x => x.name === name); return { name, label: f?.label ?? name, num: f && f.type !== 'str' }; });
      const grid = recordGrid({ path: p, table: t.id, format: doc.format, columns: cols, readonly: false, onopen: r => {
        for (const x of detail.querySelectorAll('*')) x.dispose?.();
        clear(detail, r ? recordForm({ path: p, table: t.id, index: r.index, showUnknown: true }) : h('p.muted', {}, 'Select a record.'));
      } });
      area.append(h('div', { style: { display: 'grid', gridTemplateRows: 'minmax(120px, 45%) minmax(0, 1fr)', height: '100%' } }, grid, h('div', { style: { borderTop: '1px solid var(--line)', minHeight: 0, display: 'grid' } }, detail)));
    }

    const off = on('change', () => attempt(async () => { const had = files.find(f => f.path === path); await load(); const now = files.find(f => f.path === path); if (path && !had !== !now || had?.format === 'picture') return show(path, true);
      if (now?.format && now.format !== 'picture') for (const t of (await get('doc', { path })).tables) { // amounts in the tabs
        const b = main.querySelector(`.tabs [data-table="${t.id}"]`);
        if (b && !t.single) b.textContent = `${t.title} (${t.count})`;
      }
    }));
    await load();
    await show(params.join('/'));
    reveal(path);
    return { update: p => show(p.join('/')), dispose: () => { off(); leave(); } };
  },
};
