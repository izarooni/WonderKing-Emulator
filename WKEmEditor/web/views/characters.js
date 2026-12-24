// Start values of classes, pets with their phrases, and the captions of active effects.
import { edit, get, on, routes, setValues } from '../core/api.js';
import { attempt, clear, h } from '../core/ui.js';
import { recordGrid } from '../core/grid.js';
import { recordForm } from '../core/form.js';
import { iconThumb, getSprite, spritePlayer, spriteThumb } from '../core/sprite.js';
import { askIfUsed, newIds, usedBy } from '../core/usage.js';

const PETS = 'value/basepetstatdata.dat', CLASSES = 'value/basecharacterstatdata.dat', WORDS = 'value/PetWord.dat', TEXTS = 'value/SkillAccount.dat', TABLE = 'records', MAX_PET = 34;
/** When a pet says something [004B9FF0]. The others up to 39 are free or unknown */
const SITUATIONS = { 1: 'Moving', 4: 'Attacking', 6: 'Jumping', 8: 'Called', 9: 'Hungry', 10: 'Fed', 11: 'Bag is full', 12: 'Evolved', 20: 'Standing (1)', 21: 'Standing (2)', 23: 'Using a skill', 31: 'Resting (1)', 32: 'Resting (2)' };
routes.pet = id => `#/characters/pets/${id}`;

const CSS = `
.chars { height: 100%; display: grid; grid-template-rows: auto minmax(0, 1fr); }
.chars-body { display: grid; gap: 10px; padding: 14px 16px 32px; max-width: 1000px; }
.chars-body h3 { margin-bottom: 10px; }
.chars-words { width: 100%; border-collapse: collapse; } .chars-words th { text-align: left; font-weight: 500; font-size: 12px; color: var(--muted); padding: 2px 8px 4px 0; }
.chars-words td { padding: 2px 8px 2px 0; } .chars-words td:nth-child(1) { white-space: nowrap; width: 110px; } .chars-words td:nth-child(2) { width: 84px; } .chars-words input { width: 100%; }`;

const TABS = [
  { id: 'pets', title: 'Pets', path: PETS, format: 'pets', page: petPage, columns: [{ name: 'maxMana', label: 'Mana', width: '50px', num: true }], icon: r => spriteThumb('pet', r.key, 26),
    prepare: newIds(PETS, TABLE, 'id', MAX_PET), confirmDelete: askIfUsed('pet', 'pet') },
  { id: 'classes', title: 'Classes', path: CLASSES, format: 'classes', page: classPage, columns: [], prepare: newIds(CLASSES, TABLE, 'id', 28) },
  { id: 'captions', title: 'Effect captions', path: TEXTS, format: 'skillTexts', page: captionPage, columns: [], icon: r => iconThumb('skill', r.key, 24), filter: r => r.label, readonly: true },
];

export default {
  id: 'characters', title: 'Classes and pets', order: 32,
  async mount(el, params) {
    const tabs = h('div.tabs', { role: 'tablist' }), body = h('div', { style: { minHeight: 0 } });
    let tab = null, grid = null, main = null, shown = null;
    el.append(h('style', {}, CSS), h('div.chars', {}, tabs, body));
    const release = root => { for (const e of root.querySelectorAll('*')) e.dispose?.(); };

    async function start(t) {
      release(body);
      tab = t;
      shown = null;
      clear(tabs, TABS.map(x => h(`button${x === t ? '.on' : ''}`, { type: 'button', role: 'tab', 'aria-selected': String(x === t), onclick: () => { location.hash = `#/characters/${x.id}`; } }, x.title)));
      main = h('section.main');
      const url = r => `#/characters/${t.id}/${r.key}`;
      grid = recordGrid({ path: t.path, table: TABLE, format: t.format, columns: t.columns, icon: t.icon, filter: t.filter, readonly: t.readonly, prepare: t.prepare, confirmDelete: t.confirmDelete,
        onopen: r => { if (!r) show(null); else if (location.hash !== url(r)) location.hash = url(r); else show(r); } });
      clear(body, h('div.split', {}, h('aside.side', {}, grid), main));
      await grid.ready;
    }
    function show(row) {
      if (row && shown?.key === row.key && shown.index === row.index && main.firstChild) return;
      release(main);
      shown = row;
      main.scrollTop = 0;
      clear(main, row ? tab.page(row) : h('p.empty', {}, { pets: 'Choose a pet. The client has room for ids 1 to 34.', classes: 'Choose a class. New characters start with the stats of classes 1 to 4.', captions: 'Choose a skill. These texts are shown for active effects and in the pet window.' }[tab.id]));
    }
    async function open([name, id]) {
      const t = TABS.find(x => x.id === name) ?? TABS[0];
      if (t !== tab) await start(t);
      if (id !== undefined && !grid.rows.some(r => String(r.key) === id)) await grid.reload();
      const r = id !== undefined && grid.rows.find(x => String(x.key) === id);
      if (r) grid.reveal(id);
      show(r || null);
    }
    await open(params);
    return { update: open };
  },
};

function petPage(row) {
  const uses = h('span.muted'), actions = h('select', { 'aria-label': 'Action', onchange: () => player.setAction(+actions.value) }), player = spritePlayer('pet', row.key, { scale: 2, width: 260, height: 200 });
  attempt(async () => {
    const s = await getSprite('pet', row.key);
    if (s) actions.append(...s.actions.map((a, i) => h('option', { value: i }, a.name ?? `Action ${i}`))); else actions.replaceWith(h('span.warn', {}, 'This pet has no animation yet.'));
  });
  return h('div.chars-body', {}, h('section.panel', { style: { display: 'flex', gap: '16px', flexWrap: 'wrap' } }, h('div.col', {}, player, actions, h('a', { href: '#/assets' }, 'Edit the pictures')), h('div.grow', { style: { minWidth: '280px' } }, recordForm({ path: PETS, table: TABLE, index: row.index, only: ['General'] }))),
    h('section.panel', {}, recordForm({ path: PETS, table: TABLE, index: row.index, only: ['Values', 'Evolution and skills'] })),
    h('section.panel', {}, h('h3', {}, 'What it says'), phrases(row.key)),
    h('section.panel', {}, h('h3', {}, 'Used by ', uses), usedBy('pet', row.key, { exclude: r => r.format === 'petWords', oncount: n => { uses.textContent = n ? `(${n})` : ''; } })));
}

/** Phrases for each situation: a chance and one or two texts. The client picks one of the texts */
function phrases(pet) {
  const root = h('div.col');
  let all = false;
  async function draw() {
    const { rows } = await get('rows', { path: WORDS, table: TABLE }), at = rows.find(r => r.key === pet);
    if (!at) {
      return void clear(root, h('p.muted', {}, 'This pet says nothing.'), h('div.row', {}, h('button', { type: 'button', onclick: () => attempt(async () => {
        const from = rows.at(-1), copy = await get('row', { path: WORDS, table: TABLE, index: from.index });
        await edit(WORDS, { op: 'insert', table: TABLE, records: [{ hex: copy.hex, values: { pet } }] }, 'Add pet phrases');
      }) }, `Start with the phrases of ${rows.at(-1).label || 'another pet'}`)));
    }
    const { values: { lines } } = await get('row', { path: WORDS, table: TABLE, index: at.index });
    const line = s => lines[s] ?? { chance: 0, phrase1: '', phrase2: '' };
    const set = (s, change) => attempt(async () => {
      const next = Array.from({ length: Math.max(lines.length, s + 1) }, (_, i) => ({ ...line(i) }));
      Object.assign(next[s], change);
      if ((next[s].phrase1 || next[s].phrase2) && !next[s].chance && !line(s).phrase1) next[s].chance = 30; // otherwise it would never be said
      try { await setValues(WORDS, TABLE, at.index, { lines: next }, 'Pet phrases'); } catch (e) { await draw(); throw e; }
    });
    const list = Array.from({ length: 40 }, (_, s) => s).filter(s => all || SITUATIONS[s] || line(s).phrase1);
    const focus = root.contains(document.activeElement) ? document.activeElement.dataset.at : null;
    const text = (s, n) => h('input', { type: 'text', maxLength: 89, value: line(s)[`phrase${n}`], dataset: { at: `${s}/${n}` }, 'aria-label': `${SITUATIONS[s] ?? s}, phrase ${n}`, onchange: e => set(s, { [`phrase${n}`]: e.target.value }) });
    clear(root, h('table.chars-words', {}, h('thead', {}, h('tr', {}, ['When', 'Chance %', 'Phrase', 'Or'].map(t => h('th', {}, t)))), h('tbody', {}, list.map(s => h('tr', {},
      h('td', {}, SITUATIONS[s] ?? h('span.muted', {}, `Situation ${s}`)), h('td', {}, h('input', { type: 'number', min: 0, max: 100, value: line(s).chance, disabled: !line(s).phrase1, dataset: { at: `${s}/0` }, 'aria-label': `${SITUATIONS[s] ?? s}, chance`, onchange: e => set(s, { chance: +e.target.value }) })), h('td', {}, text(s, 1)), h('td', {}, text(s, 2)))))),
    h('div.row', {}, h('button.quiet', { type: 'button', onclick: () => { all = !all; attempt(draw); } }, all ? 'Hide unknown situations' : 'Show all 40 situations'),
      h('button.quiet.danger', { type: 'button', onclick: () => attempt(() => edit(WORDS, { op: 'delete', table: TABLE, indexes: [at.index] }, 'Delete pet phrases')) }, 'Delete all phrases')));
    if (focus) root.querySelector(`[data-at="${focus}"]`)?.focus();
  }
  const off = on('change', () => { if (root.isConnected) draw().catch(() => {}); });
  root.dispose = off;
  attempt(draw);
  return root;
}

function classPage(row) {
  return h('div.chars-body', {}, h('h2', {}, row.label || `Class ${row.key}`),
    row.key > 4 && h('p.muted', {}, 'Only classes 1 to 4 are used for new characters. The records of the later classes are empty.'),
    h('section.panel', {}, recordForm({ path: CLASSES, table: TABLE, index: row.index })),
    h('p', {}, h('a', { href: '#/skills' }, 'Skills'), ' and ', h('a', { href: '#/items' }, 'items'), ' of the class can be filtered in their lists.'));
}
function captionPage(row) {
  return h('div.chars-body', {}, h('div.row', {}, iconThumb('skill', row.key, 32), h('h2', {}, row.label || `Skill ${row.key}`), h('a', { href: `#/skills/${row.key}` }, 'Open the skill')),
    h('section.panel', {}, recordForm({ path: TEXTS, table: TABLE, index: row.index, skip: ['id'] })), h('p.muted', {}, 'Some of the original texts are longer than their place and continue in the record of the next skill.'));
}
