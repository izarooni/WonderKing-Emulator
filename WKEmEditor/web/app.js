// The shell: navigation, search, undo, save and deploy. Views are the modules in web/views, see FORMATS.md.
import { allNames, get, isDirty, linkTo, loadNames, on, post, refresh, status } from './core/api.js';
import { attempt, clear, confirm, dialog, h, menu, toast } from './core/ui.js';
import { THEMES, isNight, setTheme, theme } from './core/theme.js';

const app = document.getElementById('app');
const nav = h('nav', { id: 'nav', 'aria-label': 'Sections' }), main = h('main', { id: 'view' });
const undo = h('button', { onclick: () => attempt(() => step('undo')) }, 'Undo'), redo = h('button', { onclick: () => attempt(() => step('redo')) }, 'Redo');
const save = h('button.primary', { onclick: () => attempt(saveAll), title: 'Ctrl+S' }, 'Save');
const review = h('button.quiet', { onclick: () => attempt(showChanges) });
const themeButton = h('button.quiet', { 'aria-haspopup': 'menu', title: 'Light or night colours', onclick: e => {
  const r = themeButton.getBoundingClientRect();
  menu({ preventDefault() { e.preventDefault(); }, clientX: r.left, clientY: r.bottom + 4 }, THEMES.map(([id, label]) => ({ label, key: theme() === id ? '✓' : undefined, run: () => setTheme(id) })));
} });
const showTheme = () => { themeButton.textContent = isNight() ? '☾ Night' : '☀ Light'; };
showTheme();
on('theme', showTheme);
const top = h('header', { id: 'top' }, h('a.brand', { href: '#/', style: { color: 'inherit', textDecoration: 'none' } }, 'WKEm editor'),
  h('button.find', { onclick: openSearch, style: { justifyContent: 'space-between' } }, h('span.muted', {}, 'Find a map, NPC, item, skill or quest'), h('kbd', {}, 'Ctrl K')),
  h('span.spacer'), themeButton, review, undo, redo, save, h('button', { onclick: () => attempt(deploy), title: 'Copy the saved files into the game folder' }, 'Deploy to game…'));
app.append(top, nav, main);

const views = [];
let current = null;

async function step(which) {
  const r = await post(which);
  toast(r.label ? `${which === 'undo' ? 'Undid' : 'Redid'}: ${r.label}` : `Nothing to ${which}`);
}
async function saveAll() {
  if (document.activeElement?.matches('input, textarea')) { document.activeElement.blur(); await new Promise(r => setTimeout(r, 150)); }
  await refresh();
  if (!status.dirty.length) return toast('Everything is saved');
  const { saved } = await post('save');
  await refresh();
  toast(`Saved ${saved.length} ${saved.length === 1 ? 'file' : 'files'}`);
}
const fileList = (list, extra) => h('div.scroll', { style: { maxHeight: '50vh' } }, h('table.rows', {}, h('tbody', {}, list.map(x => h('tr', {}, h('td', {}, x.path), h('td.muted', {}, x.state), extra && h('td', {}, extra(x)))))));
async function showChanges() {
  const act = await dialog({ title: 'Unsaved changes', width: 640, body: status.dirty.length ? fileList(status.dirty, x => h('button.quiet', { onclick: e => attempt(async () => { await post('revert', { paths: [x.path] }); e.target.closest('tr').remove(); }) }, 'Discard')) : h('p.muted', {}, 'Nothing has changed since the last save.'),
    buttons: [{ label: 'Close' }, ...(status.dirty.length ? [{ label: 'Discard all', danger: true, value: 'all' }] : [])] });
  if (act === 'all') { await post('revert', {}); toast('Discarded. Undo brings the changes back.'); }
}
async function deploy() {
  if (status.dirty.length && !await confirm('Save first?', `${status.dirty.length} changed files aren't saved. Only saved files are deployed.`, 'Save and continue', false)) return;
  if (status.dirty.length) await saveAll();
  const [plan, cfg] = await Promise.all([get('deploy'), get('config')]);
  if (!plan.length) return void await dialog({ title: 'Deploy to game', body: h('p', {}, `${cfg.clientDir} already has the same files.`) });
  const boxes = new Map();
  const go = await dialog({ title: `Deploy ${plan.length} ${plan.length === 1 ? 'file' : 'files'} to the game`, width: 680,
    body: h('div.col', {}, h('p', {}, `Writes to ${cfg.clientDir}. The files there are copied to ${cfg.workDir}\\backup\\game first. Close the game before you continue.`),
      fileList(plan, x => { const c = h('input', { type: 'checkbox', checked: true, 'aria-label': `Deploy ${x.path}` }); boxes.set(x.path, c); return c; })),
    buttons: [{ label: 'Cancel', value: null }, { label: 'Deploy', primary: true, run: () => [...boxes].filter(([, c]) => c.checked).map(([p]) => p) }] });
  if (!go?.length) return;
  const { deployed } = await post('deploy', { paths: go });
  toast(`Deployed ${deployed.length} ${deployed.length === 1 ? 'file' : 'files'}`);
}

function openSearch() {
  const types = [['map', 'Map'], ['npc', 'NPC'], ['item', 'Item'], ['skill', 'Skill'], ['quest', 'Quest'], ['pet', 'Pet']];
  const list = h('div', { style: { height: '50vh', overflow: 'auto' } });
  const input = h('input', { type: 'search', placeholder: 'Name or id', style: { width: '100%' }, oninput: () => draw() });
  const go = url => { input.closest('dialog').close(); location.hash = url; };
  const draw = () => {
    const q = input.value.trim().toLowerCase(), out = [];
    if (q) for (const [type, title] of types) for (const [id, n] of allNames(type)) {
      const l = linkTo(type, id);
      if (l && (String(id) === q || n.toLowerCase().includes(q))) out.push({ rank: n.toLowerCase() === q || String(id) === q ? 0 : n.toLowerCase().startsWith(q) ? 1 : 2, id, n, title, l });
    }
    out.sort((a, b) => a.rank - b.rank);
    clear(list, out.slice(0, 200).map((x, i) => h('button.quiet', { style: { display: 'flex', width: '100%' }, class: i ? '' : 'on', onclick: () => go(x.l) }, h('span.muted', { style: { width: '50px', textAlign: 'left' } }, x.title), h('span.muted.num', { style: { width: '44px' } }, String(x.id)), x.n)), q && !out.length && h('p.empty', {}, 'Nothing found.'));
  };
  input.addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); list.querySelector('button')?.click(); } if (e.key === 'ArrowDown') { e.preventDefault(); list.querySelector('button')?.focus(); } });
  dialog({ title: 'Find', body: h('div.col', {}, input, list), buttons: [{ label: 'Close' }], width: 520 });
  input.focus();
}

function showStatus() {
  const n = status.dirty.length;
  review.textContent = n ? `${n} unsaved ${n === 1 ? 'file' : 'files'}` : 'No changes';
  save.disabled = !n;
  undo.disabled = !status.undo; undo.title = status.undo ? `${status.undo} (Ctrl+Z)` : '';
  redo.disabled = !status.redo; redo.title = status.redo ? `${status.redo} (Ctrl+Y)` : '';
  document.title = `${n ? '• ' : ''}${current?.view.title ?? 'WKEm'} - WKEm editor`;
}

/** Releases listeners of elements which are about to go: every element with dispose() */
function dispose(root) { for (const el of [root, ...root.querySelectorAll('*')]) el.dispose?.(); }
async function route() {
  const parts = location.hash.replace(/^#\/?/, '').split('/').filter(Boolean).map(decodeURIComponent);
  const view = views.find(v => v.id === parts[0]) ?? views[0];
  if (!view) return void clear(main, h('p.empty', {}, 'No views are installed.'));
  const params = parts.slice(1);
  document.querySelector('.menu')?.remove();
  for (const a of nav.querySelectorAll('a')) { const is = a.dataset.id === view.id; a.classList.toggle('on', is); is ? a.setAttribute('aria-current', 'page') : a.removeAttribute('aria-current'); }
  if (current?.view === view && current.handle?.update) { await attempt(() => current.handle.update(params)); return showStatus(); }
  current?.handle?.dispose?.();
  dispose(main);
  const el = h('div', { style: { height: '100%' } });
  clear(main, el);
  main.scrollTop = 0;
  const mine = current = { view, handle: null };
  try { mine.handle = await view.mount(el, params) ?? null; }
  catch (e) { console.error(e); clear(el, h('p.empty.danger', {}, `This view failed: ${e.message}`)); }
  if (current !== mine) mine.handle?.dispose?.();
  showStatus();
}

addEventListener('keydown', e => {
  const k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey, typing = e.target.matches?.('input:not([type=checkbox]):not([type=range]), textarea');
  if (!ctrl) return;
  if (k === 's') { e.preventDefault(); attempt(saveAll); }
  else if (k === 'k') { e.preventDefault(); if (!document.querySelector('dialog[open]')) openSearch(); }
  else if (!typing && k === 'z' && !e.shiftKey) { e.preventDefault(); attempt(() => step('undo')); }
  else if (!typing && (k === 'y' || k === 'z' && e.shiftKey)) { e.preventDefault(); attempt(() => step('redo')); }
});
addEventListener('hashchange', route);
on('change', showStatus);
setInterval(() => { if (!document.hidden) refresh().catch(() => {}); }, 15000); // another tab may have changed something
document.addEventListener('visibilitychange', () => { if (!document.hidden) refresh().catch(() => {}); });

await attempt(async () => {
  const files = await (await fetch('/views.json')).json();
  const loaded = await Promise.all(files.map(f => import(`/views/${f}`).catch(e => { console.error(f, e); toast(`${f} failed to load: ${e.message}`, { error: true }); })));
  views.push(...loaded.filter(Boolean).flatMap(m => m.default ?? []).sort((a, b) => a.order - b.order));
  let last = 0;
  for (const v of views) { if (last && Math.floor(v.order / 100) !== Math.floor(last / 100)) nav.append(h('div.sep')); nav.append(h('a', { href: `#/${v.id}`, dataset: { id: v.id } }, v.title)); last = v.order; }
  await loadNames();
  await refresh();
  await route();
});
window.wkem = { isDirty, get, post }; // handy in the browser console
