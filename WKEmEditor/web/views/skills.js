// Skills: general values as a form, everything that depends on the level as a spreadsheet.
import { get, on, routes } from '../core/api.js';
import { attempt, clear, h } from '../core/ui.js';
import { recordGrid } from '../core/grid.js';
import { optionsOf, recordForm } from '../core/form.js';
import { iconSource, iconThumb, loadPicture } from '../core/sprite.js';
import { pasteImage, placeImage, replaceRegion } from '../core/image-edit.js';
import { askIfUsed, newIds, usedBy } from '../core/usage.js';
import { levelTable } from '../core/level-table.js';

const PATH = 'value/basemagicdata.dat', TABLE = 'records', MAX_ID = 799, CAPTIONS = 'value/SkillAccount.dat';
/** Pictures of skills that can't be used right now, same places */
const DARK = { 'picdata/magicpic_1.dat': 'picdata/magicpic_1_Back.dat', 'picdata/magicpic_2.dat': 'picdata/magicpic_2_back.dat', 'picdata/magicpic_3.dat': 'picdata/magicpic_3_back.dat' };
routes.skill = id => `#/skills/${id}`;
const filters = { job: '', kind: '', owner: '' };

const CSS = `
.skills { grid-template-columns: minmax(290px, 370px) minmax(0, 1fr) !important; }
.skills-head { display: flex; gap: 14px; align-items: center; padding: 14px 16px; border-bottom: 1px solid var(--line); }
.skills-head .checker { border-radius: 6px; padding: 4px; line-height: 0; }
.skills-body { display: grid; grid-template-columns: minmax(0, 1fr); gap: 10px; padding: 14px 16px 32px; }
.skills-body h3 { margin-bottom: 10px; }
.skills-icons { display: flex; gap: 20px; flex-wrap: wrap; } .skills-icons canvas { border-radius: 6px; }
@media (max-width: 800px) { .skills { grid-template-columns: minmax(0, 1fr) !important; } }`;

export default {
  id: 'skills', title: 'Skills', order: 31,
  async mount(el, params) {
    const doc = await get('doc', { path: PATH }), field = n => doc.tables[0].fields.find(f => f.name === n), names = n => Object.fromEntries(optionsOf(field(n).enum));
    const jobs = names('job'), owners = names('owner'), main = h('section.main');
    let facts = new Map(), shown = null;
    const loadFacts = async () => { facts = new Map((await get('rows', { path: PATH, table: TABLE, cols: 'job,kind,owner' })).rows.map(r => [r.index, r.values])); };
    await loadFacts();
    const choice = (key, label) => {
      const count = Map.groupBy([...facts.values()], v => v[key]);
      const s = h('select', { 'aria-label': label, style: { flex: '1 1 90px' }, onchange: () => { filters[key] = s.value; grid.reload(); } }, h('option', { value: '' }, label),
        optionsOf(field(key).enum).filter(([v]) => count.has(v)).map(([v, t]) => h('option', { value: v, selected: String(v) === filters[key] }, `${t} (${count.get(v).length})`)));
      return s;
    };
    const grid = recordGrid({
      path: PATH, table: TABLE, format: 'skills', nameLabel: 'Skill',
      columns: [{ name: 'job', label: 'Class', width: '84px', render: (v, r) => r.values.owner ? h('span.muted', {}, owners[r.values.owner] ?? '') : jobs[v] ?? String(v) }, { name: 'maxLevel', label: 'Levels', width: '42px', num: true }, { name: 'owner', label: '', width: '0px', render: () => '' }],
      icon: r => iconThumb('skill', r.key, 24),
      filter: r => { const v = facts.get(r.index); return !v || Object.entries(filters).every(([k, f]) => f === '' || String(v[k]) === f); },
      onopen: r => { if (!r) show(null); else if (location.hash !== routes.skill(r.key)) location.hash = routes.skill(r.key); else show(r); },
      prepare: newIds(PATH, TABLE, 'id', MAX_ID), confirmDelete: askIfUsed('skill', 'skill'),
    });
    el.append(h('style', {}, CSS), h('div.split.skills', {}, h('aside.side', {}, h('div.bar', {}, choice('job', 'All classes'), choice('kind', 'All kinds'), choice('owner', 'All users')), grid), main));
    const off = on('change', () => loadFacts().then(() => el.isConnected && grid.reload()).catch(() => {}));
    await grid.ready;
    open(params);

    function open([id]) {
      const r = id !== undefined && grid.rows.find(x => String(x.key) === id);
      if (r) { grid.reveal(id); show(r); }
      else if (id !== undefined) { shown = null; clear(main, h('p.empty', {}, `There is no skill ${id}.`)); }
      else show(null);
    }
    function show(row) {
      if (row && shown && shown.key === row.key && shown.index === row.index && main.firstChild) return;
      for (const e of main.querySelectorAll('*')) e.dispose?.();
      shown = row;
      if (!row) return void clear(main, h('p.empty', {}, 'Choose a skill on the left. The client has room for ids up to 799.'));
      main.scrollTop = 0;
      clear(main, skillPage(row, doc));
    }
    return { update: async p => { if (p[0] !== undefined && !grid.rows.some(x => String(x.key) === p[0])) await grid.reload(); open(p); }, dispose: off };
  },
};

function skillPage(row, doc) {
  const at = { path: PATH, table: TABLE, index: row.index }, title = h('h2'), sub = h('span.muted'), uses = h('span.muted');
  const text = (name, v) => Object.fromEntries(optionsOf(doc.tables[0].fields.find(f => f.name === name).enum))[v] ?? v;
  const page = h('div', {},
    h('header.skills-head', {}, h('div.checker', {}, iconThumb('skill', row.key, 48)), h('div.col.grow', { style: { gap: '2px' } }, title, sub)),
    h('div.skills-body', {},
      h('section.panel', {}, recordForm({ ...at, only: ['General', 'How it works', 'Learning'] })),
      h('section.panel', {}, h('h3', {}, 'Values for each level'), levelTable(at)),
      h('section.panel', {}, h('h3', {}, 'Icon'), icons(row.key)),
      row.key < 1000 && h('details.panel', { ontoggle: e => { if (e.target.open && e.target.children.length === 1) e.target.append(recordForm({ path: CAPTIONS, table: 'records', index: row.key, skip: ['id'] })); } }, h('summary', { style: { cursor: 'pointer' } }, 'Caption of the active effect')),
      h('section.panel', {}, h('h3', {}, 'Used by ', uses), usedBy('skill', row.key, { oncount: n => { uses.textContent = n ? `(${n})` : ''; } }))));
  const draw = async () => {
    const { values: v } = await get('row', at);
    title.textContent = v.name || `Skill ${v.id}`;
    sub.textContent = [`Id ${v.id}`, v.owner ? text('owner', v.owner) : text('job', v.job), text('kind', v.kind), `${v.maxLevel} ${v.maxLevel === 1 ? 'level' : 'levels'}`].join(' · ');
  };
  const off = on('change', () => { if (page.isConnected) draw().catch(() => {}); });
  page.dispose = off;
  attempt(draw);
  return page;
}

/** The place on the sheet follows from the id, so only the picture can be changed */
function icons(id) {
  const root = h('div.skills-icons');
  const draw = async () => {
    const at = await iconSource('skill', id);
    if (!at) return void clear(root, h('p.muted', {}, 'There is no place for an icon with this id.'));
    const one = async (label, pic) => {
      const c = h('canvas.pixel.checker', { width: 32, height: 32, style: { width: '96px', height: '96px' } }), b = await loadPicture(pic), place = { ...at, path: pic };
      if (b) c.getContext('2d').drawImage(b, at.x, at.y, at.w, at.h, 0, 0, at.w, at.h);
      return h('div.col', {}, h('span', {}, label), c, h('div.row', {}, h('button', { type: 'button', onclick: () => attempt(() => replaceRegion(place)) }, 'Replace…'),
        h('button', { type: 'button', onclick: () => attempt(async () => { const image = await pasteImage(); if (!image) throw new Error('There is no picture on the clipboard'); await placeImage({ ...place, image }); }) }, 'Paste')));
    };
    clear(root, await one('Usable', at.pic), await one('Not usable', DARK[at.pic]), h('p.muted', { style: { maxWidth: '40ch' } }, `The id decides the place: ${at.x}, ${at.y} on ${at.pic.split('/').pop()}. A copy with a new id needs its own picture.`));
  };
  const off = on('change', () => { if (root.isConnected) draw().catch(() => {}); });
  root.dispose = off;
  attempt(draw);
  return root;
}
