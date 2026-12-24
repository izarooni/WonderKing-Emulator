// The views "NPCs" and "Monsters": both show a part of basenpcstatdata.dat.
import { editMany, get, nameOf, on } from './api.js';
import { attempt, clear, h } from './ui.js';
import { recordGrid } from './grid.js';
import { pick } from './picker.js';
import { spriteThumb } from './sprite.js';
import { NPCS, SPRITES, deleteNpcs, duplicateNpc, freeNpcIds, isMonster, npcPanel, npcTypes, spriteCopy } from './npc-panel.js';

const idIn = hex => new DataView(Uint8Array.from(hex.slice(8, 16).match(/../g), x => parseInt(x, 16)).buffer).getInt32(0, true);

export async function mountNpcs(el, params, { base, monsters }) {
  const wanted = type => isMonster(type) === monsters, types = await npcTypes();
  const main = h('div.main'), go = id => { location.hash = `#/${base}/${id}`; };
  let panel = null;
  const kind = h('select', { 'aria-label': 'Type', onchange: () => grid.reload() }, h('option', { value: '' }, 'All types'), Object.entries(types).filter(([t]) => wanted(+t)).map(([t, n]) => h('option', { value: t }, n)));
  const grid = recordGrid({
    path: NPCS, table: 'records', format: 'npcs', icon: r => spriteThumb('npc', r.key, 26),
    columns: monsters ? [{ name: 'level', label: 'Level', width: '38px', num: true }, { name: 'hp', label: 'HP', width: '64px', num: true, render: v => v === 2147483647 ? 'max' : String(v) }, { name: 'type', label: 'Type', width: '78px', render: v => (types[v] ?? String(v)).replace(/ (monster|object)$/, '') }]
      : [{ name: 'type', label: 'Type', width: '136px', render: v => types[v] ?? v }],
    filter: r => wanted(r.values.type) && (kind.value === '' || r.values.type === +kind.value),
    toolbar: [kind, monsters && h('a.button', { href: `#/${base}/table` }, 'Balance table')].filter(Boolean),
    onopen: r => r && `${r.key}` !== shownId() && go(r.key),
    confirmDelete: async rows => { if (await deleteNpcs(rows)) { show(null); history.replaceState(null, '', `#/${base}`); } return false; },
    prepare: async (records, why) => {
      if (why === 'add') {
        const from = await pick('npc');
        const id = from && await duplicateNpc(from, 'New from');
        if (id) go(id);
        return null;
      }
      if (why === 'duplicate' && records.length === 1) { const id = await duplicateNpc(idIn(records[0].hex)); if (id) go(id); return null; }
      const ids = await freeNpcIds(records.length), next = records.map((r, i) => ({ hex: r.hex, values: { id: ids[i] } }));
      const sprites = await Promise.all(records.map((r, i) => spriteCopy(idIn(r.hex), ids[i])));
      await editMany([{ path: NPCS, ops: [{ op: 'insert', records: next }] }, { path: SPRITES, ops: sprites }], `${why === 'paste' ? 'Paste' : 'Duplicate'} ${records.length === 1 ? 'an NPC' : `${records.length} NPCs`}`);
      go(ids[0]);
      return null;
    },
  });
  const shownId = () => panel ? String(panel.npcId) : null;
  function show(id) {
    panel?.dispose();
    panel = null;
    if (id === null) return void clear(main, h('div.empty', {}, h('p', {}, monsters ? 'Choose a monster to see its stats, drops and maps.' : 'Choose an NPC to see its shop, quests and maps.'), h('p', {}, 'Add makes a new one from an existing one. Ctrl+C, Ctrl+X and Ctrl+V work in the list.')));
    clear(main, panel = npcPanel(id, { onadd: go, ondelete: () => { show(null); history.replaceState(null, '', `#/${base}`); } }));
    main.scrollTop = 0;
  }
  el.append(h('div.split', { style: { gridTemplateColumns: 'minmax(300px, 440px) minmax(0, 1fr)' } }, h('div.side', {}, grid), main));
  if (innerWidth <= 800) el.firstChild.style.gridTemplateColumns = '';
  await grid.ready;
  async function update(params) {
    if (!params[0]) return show(null);
    const id = +params[0];
    let row = grid.rows.find(r => r.key === id);
    if (!row) { await grid.reload(); row = grid.rows.find(r => r.key === id); }
    if (row && !wanted(row.values.type)) return void location.replace(`#/${monsters ? 'npcs' : 'monsters'}/${params.join('/')}`);
    if (row) { if (kind.value !== '' && row.values.type !== +kind.value) { kind.value = ''; await grid.reload(); } grid.reveal(id); }
    if (shownId() !== String(id)) show(id);
  }
  await update(params);
  return { update };
}

// ---- balance table
const COLUMNS = [['level', 'Level'], ['hp', 'HP'], ['exp', 'Exp'], ['attackMin', 'Attack min'], ['attackMax', 'Attack max'], ['defense', 'Defense'], ['accuracy', 'Accuracy'], ['evasion', 'Evasion'], ['magicEvasion', 'M. evasion'], ['speed', 'Speed'], ['moneyMin', 'Zed min'], ['moneyMax', 'Zed max'], ['moneyChance', 'Zed %']];
const H = 30;
/** All monsters with their main numbers. Click a number to change it, Enter and Tab go on to the next one. */
export async function mountBalance(el) {
  let rows = [], sort = 'level', down = false, editing = null;
  const template = `50px 34px minmax(140px, 1.6fr) ${COLUMNS.map(() => 'minmax(74px, 1fr)').join(' ')}`;
  const inner = h('div', { style: { position: 'relative' } }), head = h('div.line.head', { style: { gridTemplateColumns: template } });
  const search = h('input', { type: 'search', placeholder: 'Name or id', oninput: () => draw() }), alive = h('input', { type: 'checkbox', checked: true, onchange: () => draw() });
  const body = h('div.body', { onscroll: () => { if (!editing) draw(); } }, h('div', { style: { minWidth: '1240px' } }, head, inner));
  const grid = h('div.grid', { style: { height: '100%' } }, h('div.bar', {}, h('a.button', { href: '#/monsters' }, 'Back to the list'), search, h('label.row', {}, alive, 'Only with experience'), h('span.muted', {}, 'Click a number to change it')), body);
  const visible = () => {
    const q = search.value.trim().toLowerCase();
    return rows.filter(r => isMonster(r.values.type) && (!alive.checked || r.values.exp > 0) && (!q || String(r.key) === q || r.label.toLowerCase().includes(q)))
      .sort((a, b) => { const v = r => sort === 'id' ? r.key : sort === 'name' ? r.label : r.values[sort], x = v(a), y = v(b); return (x < y ? -1 : x > y ? 1 : a.key - b.key) * (down ? -1 : 1); });
  };
  const by = (k, t) => h('button.quiet', { type: 'button', style: { padding: 0, minHeight: 0, fontSize: '12px' }, onclick: () => { down = sort === k ? !down : false; sort = k; draw(); } }, t, sort === k ? down ? ' ↓' : ' ↑' : '');
  function draw() {
    clear(head, by('id', 'Id'), h('span'), by('name', 'Name'), COLUMNS.map(([k, t]) => h('span.num', {}, by(k, t))));
    const list = visible(), from = Math.max(0, Math.floor(body.scrollTop / H) - 5), to = Math.min(list.length, from + Math.ceil((body.clientHeight || 700) / H) + 12);
    inner.style.height = `${list.length * H}px`;
    clear(inner, list.slice(from, to).map((r, i) => h('div.line', { style: { gridTemplateColumns: template, top: `${(from + i) * H}px` }, dataset: { id: r.key } }, h('span.key', {}, String(r.key)), h('span', {}, spriteThumb('npc', r.key, 26)),
      h('a', { href: `#/monsters/${r.key}` }, r.label || 'no name'), COLUMNS.map(([k], c) => cell(r, k, c)))));
    if (!list.length) clear(inner, h('p.empty', {}, 'Nothing matches the filter.'));
  }
  function cell(r, k, c) {
    const b = h('button.quiet.num', { type: 'button', style: { justifyContent: 'flex-end', padding: '0 4px', minHeight: '24px' }, 'aria-label': `${COLUMNS[c][1]} of ${nameOf('npc', r.key)}`, onclick: () => change(b, r, k, c) }, String(r.values[k]));
    return b;
  }
  function change(b, r, k, c) {
    let done = false;
    const input = h('input.num', { type: 'number', step: k === 'speed' ? 'any' : 1, value: r.values[k], style: { padding: '0 4px', minHeight: '24px', width: '100%' } });
    editing = input;
    const finish = (save, step) => {
      if (done) return;
      done = true;
      editing = null;
      const v = +input.value, list = visible(), at = list.indexOf(r);
      // the next cell is found by id because saving may sort the rows again
      const next = step && (step === 'down' ? [list[at + 1], c] : c + step < 0 ? [list[at - 1], COLUMNS.length - 1] : c + step >= COLUMNS.length ? [list[at + 1], 0] : [r, c + step]);
      attempt(async () => {
        try { if (save && input.value !== '' && v !== r.values[k]) { await editMany([{ path: NPCS, ops: [{ op: 'set', index: r.index, values: { [k]: v } }] }], `${r.label}: ${COLUMNS[c][1]}`); await load(); } }
        finally { draw(); if (next?.[0]) inner.querySelector(`[data-id="${next[0].key}"]`)?.children[3 + next[1]]?.click(); }
      });
    };
    input.addEventListener('blur', () => finish(true));
    input.addEventListener('keydown', e => {
      if (e.key === 'Enter') { e.preventDefault(); finish(true, 'down'); } else if (e.key === 'Tab') { e.preventDefault(); finish(true, e.shiftKey ? -1 : 1); } else if (e.key === 'Escape') finish(false);
    });
    b.replaceWith(input);
    input.focus();
    input.select();
  }
  const load = async () => { rows = (await get('rows', { path: NPCS, cols: ['type', ...COLUMNS.map(c => c[0])].join(',') })).rows; };
  el.append(grid);
  await load();
  draw();
  const off = on('change', () => attempt(async () => { await load(); if (!editing) draw(); }));
  return { dispose: off };
}
