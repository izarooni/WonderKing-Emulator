// Quests with goals, rewards and what the NPCs say about them, and the dialogues of every NPC.
// A quest is spread over three files, the server keeps them in step (server/api/quests.js).
import { allNames, edit, get, linkTo, nameOf, on, post, routes } from '../core/api.js';
import { attempt, clear, confirm, debounce, dialog, h, menu, prompt, toast } from '../core/ui.js';
import { clearCut, copyRecords, hexOf, readClipboard } from '../core/clipboard.js';
import { listInput, valueInput } from '../core/form.js';
import { recordGrid } from '../core/grid.js';
import { pick, refInput } from '../core/picker.js';
import { spriteThumb } from '../core/sprite.js';

const DEFS = 'value/SubSct2.dat', TALKS = 'value/SubSct1.dat', NO_NPC = 999;
const LINE = 90, WRAP = 70, DESCRIPTION_LINES = 15, DESCRIPTION_LENGTH = 34, VISIBLE_LINES = 6;
const ACTIONS = { 1: 'Go to page', 2: 'Accept or complete', 3: 'Do nothing', 4: 'Close' };
routes.quest = id => `#/quests/${id}`;
const talkUrl = (map, npc) => `#/quests/talk/${map}/${npc}`;
const mapName = id => id === NO_NPC ? 'No map' : nameOf('map', id) || `Map ${id}`;
const npcName = id => id === NO_NPC ? 'No NPC' : nameOf('npc', id) || `NPC ${id}`;
const questName = id => nameOf('quest', id) || `Quest ${id}`;
const plural = (n, one, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

const css = `
.quest-page { padding: 14px; display: grid; grid-template-columns: minmax(0, 1fr); gap: 14px; max-width: 1100px; }
.quest-page .form { grid-template-columns: minmax(0, 1fr); }
.quest-head { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
.quest-head input.title { font-size: 17px; font-weight: 600; flex: 1 1 260px; }
.quest-warn { border-color: var(--warn); }
.quest-text { font-family: var(--mono); font-size: 12.5px; line-height: 1.5; white-space: pre; overflow-x: auto; }
.quest-chips { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
.quest-chip { display: inline-flex; align-items: center; border: 1px solid var(--line); background: var(--raised); border-radius: 14px; padding: 0 4px 0 10px; }
.quest-chip button { padding: 0 6px; min-height: 24px; }
.quest-talk { background: var(--panel); border: 1px solid var(--line); border-radius: 8px; }
.quest-talk > summary { display: flex; gap: 10px; align-items: center; padding: 8px 12px; cursor: pointer; list-style: none; }
.quest-talk > summary::before { content: '▸'; color: var(--muted); } .quest-talk[open] > summary::before { content: '▾'; }
.quest-talk > summary .first { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; flex: 1; min-width: 0; }
.quest-talk.cut { opacity: .45; }
.quest-talk .inside { padding: 4px 12px 12px; display: grid; gap: 12px; }
.quest-sheet { border-left: 3px solid var(--accent); padding-left: 12px; display: grid; gap: 8px; }
.quest-answer { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.quest-answer input { flex: 1 1 140px; max-width: 320px; }
.quest-place { display: flex; width: 100%; border: 0; border-radius: 0; background: none; text-align: left; gap: 8px; padding: 3px 12px 3px 22px; color: inherit; text-decoration: none; align-items: center; }
.quest-place:hover { background: var(--bg); } .quest-place.on { background: var(--accent-bg); }
.quest-place > span:first-of-type { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.quest-map { padding: 8px 12px 2px; font-weight: 600; font-size: 12px; color: var(--muted); }
`;

const openTalks = new Set(); // which conversations are unfolded, kept while moving between views
let pageClip = null;

/** Draws again without losing the place: focus and scroll position */
function redraw(root, draw) {
  const all = () => [...root.querySelectorAll('input, select, textarea, button, summary')], at = all().indexOf(document.activeElement), before = document.activeElement;
  const kind = at >= 0 ? `${before.tagName}${before.type ?? ''}` : '', same = at >= 0 ? all().slice(0, at).filter(e => `${e.tagName}${e.type ?? ''}` === kind).length : 0;
  const scroller = root.closest('.main') ?? root, top = scroller.scrollTop;
  draw();
  scroller.scrollTop = top;
  if (at >= 0) all().filter(e => `${e.tagName}${e.type ?? ''}` === kind)[same]?.focus({ preventScroll: true });
}
/** Breaks a line that doesn't fit at a space */
function wrap(line) {
  const out = [];
  while (line.length > LINE) { const cut = line.lastIndexOf(' ', WRAP), n = cut > 0 ? cut : WRAP; out.push(line.slice(0, n)); line = line.slice(n).trimStart(); }
  return [...out, line];
}
const toLines = text => text === '' ? [] : text.replace(/\r/g, '').split('\n').flatMap(wrap);

/** Asks for map and NPC */
async function askPlace(title, { map = 0, npc = 0, label = 'OK' } = {}) {
  const v = { map, npc };
  return dialog({
    title, width: 520, body: h('div.col', {}, h('div.field', {}, h('span.muted', {}, 'Map'), refInput('map', map, x => { v.map = x; })), h('div.field', {}, h('span.muted', {}, 'NPC'), refInput('npc', npc, x => { v.npc = x; }))),
    buttons: [{ label: 'Cancel', value: null }, { label, primary: true, run: () => { if (!v.map || !v.npc) throw new Error('Choose a map and an NPC'); return v; } }],
  });
}
async function askNewQuest({ map = 0, npc = 0 } = {}) {
  const v = { title: 'New quest', map, npc, finishMap: 0, finishNpc: 0 };
  const row = (label, type, name) => h('div.field', {}, h('span.muted', {}, label), refInput(type, v[name], x => { v[name] = x; }));
  const title = h('input', { type: 'text', value: v.title, maxLength: 40, style: { width: '100%' } });
  return dialog({
    title: 'New quest', width: 520, body: h('div.col', {}, h('label.field', {}, h('span.muted', {}, 'Title'), title), row('Starts on map', 'map', 'map'), row('Starts at NPC', 'npc', 'npc'),
      h('p.muted', {}, 'Leave the next two empty if the quest ends where it starts.'), row('Ends on map', 'map', 'finishMap'), row('Ends at NPC', 'npc', 'finishNpc')),
    buttons: [{ label: 'Cancel', value: null }, { label: 'Create', primary: true, run: () => {
      if (!title.value.trim()) throw new Error('The quest needs a title');
      if (!v.map || !v.npc) throw new Error('Choose the map and NPC where the quest starts');
      return { title: title.value.trim(), map: v.map, npc: v.npc, finishMap: v.finishMap || v.map, finishNpc: v.finishNpc || v.npc };
    } }],
  });
}
async function deleteQuests(ids) {
  const details = await Promise.all(ids.map(id => get('quest', { id }).catch(() => null))), needed = [...new Set(details.flatMap(d => d?.neededBy ?? []))].filter(id => !ids.includes(id));
  const what = ids.length === 1 ? questName(ids[0]) : `${ids.length} quests`;
  if (!await confirm(`Delete ${what}?`, `Removes the quest with everything the NPCs say about it and its rewards.${needed.length ? ` These quests no longer require it: ${needed.map(questName).join(', ')}.` : ''}`, 'Delete')) return false;
  await post('quest-delete', { ids });
  toast(`Deleted ${what}. Ctrl+Z brings it back.`);
  return true;
}

// ---- conversations
/** One talk, unfolding into its pages. d: answer of /api/dialogue, t: one of its talks */
function talkCard(d, t, { siblings = [], quest } = {}) {
  const key = `${d.map}:${d.npc}:${t.offer}:${t.values.completes ?? ''}:${t.values.during ?? ''}:${siblings.filter(x => x.title === t.title).indexOf(t)}`;
  const pages = t.values.pages, who = npcName(d.npc);
  const save = (values, label = `Edit what ${who} says`) => attempt(async () => {
    try { await edit(TALKS, { op: 'set', table: 'talks', index: t.index, values }, label); } catch (e) { root.dispatchEvent(new CustomEvent('talkfailed', { bubbles: true })); throw e; }
  });
  const setPages = (next, label) => save({ pages: next }, label);
  const setPage = (i, change) => setPages(pages.with(i, { ...pages[i], ...change }));
  const freeNumber = list => { let n = 1; while (list.some(p => p.number === n)) n++; return n; };
  const insertPage = (i, page) => setPages(pages.toSpliced(i, 0, { ...page, number: freeNumber(pages) }), 'Add a page');
  const removePage = i => {
    const n = pages[i].number;
    // answers that lead there close the window instead
    return setPages(pages.toSpliced(i, 1).map(p => ({ ...p, answers: p.answers.map(a => a.action === 1 && a.page === n ? { ...a, action: 4, page: 0 } : a) })), 'Delete a page');
  };
  const blankPage = () => ({ lines: [], answers: [{ action: 4, page: 0, text: '2' }] });

  function answerRow(p, i, a, n) {
    const set = change => setPage(i, { answers: p.answers.with(n, { ...a, ...change }) });
    return h('div.quest-answer', {}, h('span.muted', {}, `Answer ${n + 1}`),
      h('select', { 'aria-label': `What answer ${n + 1} does`, onchange: e => { const action = +e.target.value; set({ action, page: action === 1 ? pages.find(x => x !== p)?.number ?? p.number : 0 }); } }, Object.entries(ACTIONS).map(([v, l]) => h('option', { value: v, selected: +v === a.action }, l))),
      a.action === 1 && h('select', { 'aria-label': 'Page', onchange: e => set({ page: +e.target.value }) }, pages.map(x => h('option', { value: x.number, selected: x.number === a.page }, `Page ${x.number}`))),
      h('input', { type: 'text', value: a.text, maxLength: LINE, 'aria-label': `Text of answer ${n + 1}`, title: 'The game shows pictures instead of this text', onchange: e => set({ text: e.target.value }) }),
      h('button.quiet.danger', { type: 'button', title: 'Delete answer', 'aria-label': `Delete answer ${n + 1}`, onclick: () => setPage(i, { answers: p.answers.toSpliced(n, 1) }) }, '×'));
  }
  function pageBox(p, i) {
    const lines = p.lines.filter(l => l.text !== undefined), special = p.lines.filter(l => l.hex !== undefined);
    const info = h('span.muted'), count = v => { const n = toLines(v).length; info.textContent = `${plural(n, 'line')}${n > VISIBLE_LINES ? `, the game shows ${VISIBLE_LINES} at a time` : ''}`; };
    const text = h('textarea.quest-text', { value: lines.map(l => l.text).join('\n'), rows: Math.max(3, lines.length + 1), spellcheck: true, 'aria-label': `Text of page ${p.number}`,
      oninput: e => count(e.target.value), onchange: e => setPage(i, { lines: [...toLines(e.target.value).map(x => ({ text: x })), ...special] }) });
    count(text.value);
    const context = e => menu(e, [{ label: 'Copy page', run: () => { pageClip = { page: p }; toast('Page copied'); } }, { label: 'Cut page', run: async () => { pageClip = { page: p }; await removePage(i); } },
      { label: 'Paste page after', disabled: !pageClip?.page, run: () => insertPage(i + 1, pageClip.page) }, { label: 'Duplicate page', run: () => insertPage(i + 1, p) }, { label: 'Add page after', run: () => insertPage(i + 1, blankPage()) }, null,
      { label: 'Copy answers', disabled: !p.answers.length, run: () => { pageClip = { ...pageClip, answers: p.answers }; toast(`${plural(p.answers.length, 'answer')} copied`); } }, { label: 'Paste answers', disabled: !pageClip?.answers, run: () => setPage(i, { answers: [...p.answers, ...pageClip.answers.map(a => a.action === 1 && !pages.some(x => x.number === a.page) ? { ...a, action: 4, page: 0 } : a)] }) }, null,
      { label: 'Delete page', danger: true, run: () => removePage(i) }]);
    return h('div.quest-sheet', {}, h('div.row', {}, h('strong', {}, `Page ${p.number}`), info, h('span.spacer'), h('button.quiet', { type: 'button', 'aria-label': `Actions for page ${p.number}`, onclick: context }, 'Page…')), text,
      special.length > 0 && h('p.muted', {}, `${plural(special.length, 'special line')} not shown here`), p.answers.map((a, n) => answerRow(p, i, a, n)),
      h('div.row', {}, h('button', { type: 'button', onclick: () => setPage(i, { answers: [...p.answers, { action: 4, page: 0, text: '2' }] }) }, 'Add answer'), p.answers.length > 2 && h('span.warn', {}, 'The game shows only two answers.')));
  }
  const first = pages[0]?.lines.find(l => l.text)?.text ?? '', id = t.offer || t.values.completes || t.values.during;
  const about = t.offer ? 'Offers' : t.values.completes ? 'Completes' : t.values.during ? 'During' : 'Greeting';
  const extra = t.offer ? [] : d.fields.filter(f => !['completes', 'during'].includes(f.name) && t.values[f.name]);
  const at = siblings.indexOf(t);
  const root = h('details.quest-talk', { open: openTalks.has(key), ontoggle: () => { root.open ? openTalks.add(key) : openTalks.delete(key); } },
    h('summary', { oncontextmenu: e => context(e) }, h('strong', {}, about), id && !quest ? h('a', { href: routes.quest(id) }, questName(id)) : '', quest && h('span.muted', {}, who), h('span.first.muted', {}, first), extra.length > 0 && h('span.muted', {}, 'has conditions'), h('button.quiet', { type: 'button', 'aria-label': 'Actions for this conversation', onclick: e => context(e) }, '…')));
  function context(e) {
    e.preventDefault();
    const move = to => edit(TALKS, { op: 'move', table: 'talks', index: t.index, to: siblings[to].index }, `Move a talk of ${who}`);
    menu(e, [
      { label: 'Copy', run: () => copyTalk(t, false) }, { label: 'Cut', run: () => copyTalk(t, true) }, siblings.length > 0 && { label: 'Paste after', run: () => pasteTalk(d, t.index + 1) },
      ...(siblings.length ? [null, { label: 'Move up', disabled: at <= 0, run: () => move(at - 1) }, { label: 'Move down', disabled: at >= siblings.length - 1, run: () => move(at + 1) }] : [{ label: `Open all of ${who}`, run: () => { location.hash = talkUrl(d.map, d.npc); } }]), null,
      t.offer ? { label: 'Delete quest…', danger: true, run: () => deleteQuests([t.offer]) } : { label: 'Delete', danger: true, run: async () => { await edit(TALKS, { op: 'delete', table: 'talks', indexes: [t.index] }, `Delete a talk of ${who}`); toast('Deleted. Ctrl+Z brings it back.'); } },
    ]);
  }
  root.append(h('div.inside', {}, !t.offer && h('div.form', {}, h('fieldset', {}, h('legend', {}, 'Shown when'), h('div.fields', {}, d.fields.map(f => h(`${f.ref ? 'div' : 'label'}.field`, {}, h('span', { title: f.help }, f.label), valueInput(f, t.values[f.name], v => save({ [f.name]: v }))))))),
    pages.map(pageBox), h('div.row', {}, h('button', { type: 'button', onclick: () => insertPage(pages.length, blankPage()) }, 'Add page'), pageClip?.page && h('button', { type: 'button', onclick: () => insertPage(pages.length, pageClip.page) }, 'Paste page'))));
  return root;
}
async function copyTalk(t, cut) {
  await copyRecords({ path: TALKS, format: 'dialogues', table: 'talks', cut, indexes: [t.index], records: await hexOf(TALKS, 'talks', [t.index]) });
  toast(`${t.title} ${cut ? 'cut. Paste to move' : 'copied'}`);
}
/** An offer stands for its quest: pasting a copy makes a new quest, pasting a cut one moves where the quest starts */
async function pasteTalk({ map, npc }, index) {
  const c = await readClipboard();
  if (c?.kind !== 'dialogues/talks') throw new Error('Copy a conversation first');
  const u16 = (hex, o) => parseInt(hex.slice(o * 2 + 2, o * 2 + 4) + hex.slice(o * 2, o * 2 + 2), 16), hexes = c.records.map(r => r.hex);
  // a talk that completes a quest stands for the end of it when it goes to another NPC
  const movesAway = c.cut && hexes.some(x => u16(x, 0) !== map || u16(x, 2) !== npc);
  const ends = c.cut ? hexes.filter(x => x.slice(10, 12) !== 'c1' && u16(x, 9)).map(x => u16(x, 9)) : [];
  const offers = hexes.filter(x => x.slice(10, 12) === 'c1').map(x => u16(x, 9)), plain = hexes.filter(x => x.slice(10, 12) !== 'c1' && !(movesAway && u16(x, 9))).map(hex => ({ hex, values: { map, npc } }));
  if (movesAway) for (const id of ends) await post('quest', { id, values: { finishMap: map, finishNpc: npc }, label: `Move the end of ${questName(id)}` });
  if (offers.length && c.cut) for (const id of offers) await post('quest', { id, values: { map, npc }, label: `Move the start of ${questName(id)}` });
  else if (offers.length) await post('quest-add', { quests: offers.map(from => ({ from, map, npc })) });
  if (plain.length) {
    const gone = c.cut?.indexes ?? [], ops = [];
    if (gone.length) ops.push({ op: 'delete', table: 'talks', indexes: gone });
    ops.push({ op: 'insert', table: 'talks', index: index === undefined ? undefined : index - gone.filter(i => i < index).length, records: plain });
    await edit(TALKS, ops, `${c.cut ? 'Move' : 'Paste'} a talk`);
  }
  clearCut();
}

// ---- one quest
function questPage(id, { go }) {
  const root = h('div.quest-page');
  let turn = 0;
  async function draw() {
    const mine = ++turn;
    let q;
    if (!allNames('quest').some(([x]) => x === id)) return void clear(root, h('p.empty', {}, 'This quest doesn\'t exist.'));
    try { q = await get('quest', { id }); } catch (e) { return void clear(root, h('p.empty', {}, e.message)); }
    const places = [...new Map(q.talks.map(t => [`${t.map}:${t.npc}`, t])).values()], talks = await Promise.all(places.map(({ map, npc }) => get('dialogue', { map, npc })));
    if (mine === turn) redraw(root, () => clear(root, content(q, talks)));
  }
  function content(q, dialogues) {
    const v = q.values, title = v.title || `quest ${id}`;
    const save = (values, label = `${title}: change`) => attempt(async () => { try { await post('quest', { id, values, label }); } catch (e) { await draw(); throw e; } });
    const field = name => {
      const f = q.fields[name], value = v[name];
      if (value === undefined) return null;
      const change = x => save({ [name]: x }, `${title}: ${f.label}`);
      if (f.type === 'list') return h('div.field.wide', {}, h('span', { title: f.help }, f.label), listInput(f, value, change));
      return h(`${f.ref ? 'div' : 'label'}.field`, {}, h('span', { title: f.help }, f.label), valueInput(f, value, change));
    };
    const section = (name, ...children) => h('fieldset', {}, h('legend', {}, name), h('div.fields', {}, children));
    const place = (label, map, npc, names) => h('div.field.wide', {}, h('span', {}, label), h('div.row', {}, npc !== NO_NPC && spriteThumb('npc', npc, 36), refInput('npc', npc, x => save({ [names[1]]: x }, `${title}: ${label}`)), refInput('map', map, x => save({ [names[0]]: x }, `${title}: ${label}`)), h('a.button', { href: talkUrl(map, npc) }, 'Dialogues')));
    const end = q.talks.find(t => t.kind === 'completes'), before = (v.prerequisites ?? []).filter(Boolean);
    const setBefore = list => save({ prerequisites: [...list, 0, 0, 0, 0, 0].slice(0, 5) }, `${title}: quests before`);
    const shown = x => Array.isArray(x) ? x.map(r => typeof r === 'object' ? `${nameOf('item', r.id) || nameOf('npc', r.id) || r.id} × ${r.count}` : r).join(', ') || 'nothing' : String(x);
    let last = v.description ? v.description.length : 0;
    while (last > 0 && !v.description[last - 1]) last--;
    const text = v.description && h('textarea.quest-text', { value: v.description.slice(0, last).join('\n'), rows: Math.max(5, last + 1), style: { maxWidth: '44ch' }, 'aria-label': 'Description', onchange: e => attempt(async () => {
      const lines = e.target.value.replace(/\r/g, '').replace(/\n+$/, '').split('\n'), long = lines.findIndex(l => l.length > DESCRIPTION_LENGTH);
      e.target.classList.toggle('invalid', long >= 0 || lines.length > DESCRIPTION_LINES);
      if (long >= 0) throw new Error(`Line ${long + 1} has ${lines[long].length} characters, the limit is ${DESCRIPTION_LENGTH}`);
      if (lines.length > DESCRIPTION_LINES) throw new Error(`The limit is ${DESCRIPTION_LINES} lines`);
      await save({ description: [...lines, ...Array(DESCRIPTION_LINES - lines.length).fill('')] }, `${title}: description`);
    }) });
    return [
      h('div.quest-head', {}, h('span.muted.num', {}, `#${id}`), h('input.title', { type: 'text', value: v.title ?? '', maxLength: 40, 'aria-label': 'Title', onchange: e => save({ title: e.target.value }, `Rename ${title}`) }),
        h('button', { onclick: () => attempt(async () => { const { ids } = await post('quest-add', { quests: [{ from: id }] }); go(ids[0]); }) }, 'Duplicate'),
        h('button', { onclick: () => attempt(async () => { const n = await prompt('Change the id', id, { type: 'number', label: 'Change', hint: 'Other quests and dialogues follow. Characters who already have the quest keep the old id.' }); if (n !== null && +n !== id) { const r = await post('quest', { id, values: { id: +n }, label: `${title}: id ${n}` }); go(r.id); } }) }, 'Change id…'),
        h('button.danger', { onclick: () => attempt(async () => { if (await deleteQuests([id])) go(null); }) }, 'Delete')),
      (q.problems.length > 0 || q.differences.length > 0) && h('div.panel.quest-warn.col', {}, q.problems.map(p => h('p', {}, p)),
        q.differences.length > 0 && h('p', {}, 'The files of this quest don\'t agree. Choose which value to keep, or repair to keep the first of each:'),
        q.differences.map(d => h('div.row', {}, h('strong', {}, q.fields[d.field]?.label ?? 'Limits'), d.values.map(x => h('button', { title: `Use this value everywhere`, onclick: () => save({ [d.field]: x.value }, `${title}: repair`) }, `${x.title}: ${shown(x.value)}`)))),
        (q.differences.length > 0 || q.problems.length > 0) && h('div.row', {}, h('button.primary', { onclick: () => attempt(async () => {
          let values = {};
          if (v.map === undefined) { const at = await askPlace('Where does it start?', { npc: v.npc, label: 'Repair' }); if (!at) return; values = at; }
          await post('quest', { id, values, all: true, label: `Repair ${title}` });
        }) }, 'Repair'))),
      h('div.form', {},
        section('Start and end', v.map !== undefined && place('Starts at', v.map, v.npc, ['map', 'npc']), end && place('Ends at', end.map, end.npc, ['finishMap', 'finishNpc'])),
        text && h('fieldset', {}, h('legend', {}, 'Description'), text, h('p.muted', {}, `Up to ${DESCRIPTION_LINES} lines of ${DESCRIPTION_LENGTH} characters. The first empty line ends the text in the game.`)),
        section('Requirements', ['minLevel', 'level', 'job', 'requiredItem'].map(field), h('div.field.wide', {}, h('span', {}, 'Quests to complete before'), h('div.quest-chips', {},
          before.map(p => h('span.quest-chip', {}, h('a', { href: routes.quest(p) }, questName(p)), h('button.quiet', { type: 'button', 'aria-label': `Remove ${questName(p)}`, onclick: () => setBefore(before.filter(x => x !== p)) }, '×'))), !before.length && h('span.muted', {}, 'None'),
          before.length < 5 && h('button', { type: 'button', onclick: () => attempt(async () => { const p = await pick('quest'); if (p && p !== id && !before.includes(p)) await setBefore([...before, p]); }) }, 'Add quest…'))),
        q.neededBy.length > 0 && h('div.field.wide', {}, h('span', {}, 'Needed for'), h('div.quest-chips', {}, q.neededBy.map(p => h('a', { href: routes.quest(p) }, questName(p)))))),
        section('Goals', ['items', 'kills', 'deliverItem', 'mission'].map(field), v.mission > 0 && h('p.muted.wide', {}, 'What clears the mission is set in quests.ini of the server.')),
        section('Rewards', ['zed', 'exp', 'skillPoints', 'advancement', 'rewards', 'choices'].map(field)),
        section('Limits', ['hitLimit', 'hours', 'minutes', 'seconds', 'waits', 'completeNpc'].map(field))),
      h('h3', {}, 'What the NPCs say'),
      ['offer', 'during', 'completes'].flatMap(kind => q.talks.filter(t => t.kind === kind)).map(t => { const d = dialogues.find(x => x.map === t.map && x.npc === t.npc), talk = d?.talks.find(x => x.index === t.index); return talk && talkCard(d, talk, { quest: id }); }),
      h('div.row', {}, ['during', 'completes'].map(kind => v.map !== undefined && !q.talks.some(t => t.kind === kind) && h('button', { onclick: () => attempt(() => edit(TALKS, { op: 'insert', table: 'talks', records: [{ values: kind === 'during' ? { map: v.map, npc: v.npc, during: id, completes: 0 } : { map: v.map, npc: v.finishNpc || v.npc, completes: id, during: 0, pages: [{ number: 1, lines: [], answers: [{ action: 2, page: 0, text: '1' }, { action: 4, page: 0, text: '2' }] }] } }] }, `${title}: add a talk`)) }, kind === 'during' ? 'Add a talk for the quest in progress' : 'Add a talk that completes it'))),
    ];
  }
  root.addEventListener('talkfailed', draw);
  const off = on('change', () => { if (root.isConnected) draw(); });
  root.dispose = off;
  root.ready = draw();
  return root;
}

// ---- all talks of an NPC
function dialoguePage(map, npc) {
  const root = h('div.quest-page');
  let turn = 0;
  async function draw() {
    const mine = ++turn, d = await get('dialogue', { map, npc });
    if (mine !== turn) return;
    redraw(root, () => clear(root, [
      h('div.quest-head', {}, npc !== NO_NPC && spriteThumb('npc', npc, 40), h('div.grow', {}, h('h2', {}, linkTo('npc', npc) && npc !== NO_NPC ? h('a', { href: linkTo('npc', npc) }, npcName(npc)) : npcName(npc)), h('span.muted', {}, linkTo('map', map) && map !== NO_NPC ? h('a', { href: linkTo('map', map) }, mapName(map)) : mapName(map))),
        h('button', { onclick: () => attempt(() => edit(TALKS, { op: 'insert', table: 'talks', index: d.talks.length ? d.talks.at(-1).index + 1 : undefined, records: [{ values: { map, npc } }] }, `Add a talk to ${npcName(npc)}`)) }, 'Add talk'),
        h('button', { onclick: () => attempt(async () => { const v = await askNewQuest({ map, npc }); if (v) { const { ids } = await post('quest-add', { quests: [v] }); location.hash = routes.quest(ids[0]); } }) }, 'New quest…'),
        h('button', { onclick: () => attempt(() => pasteTalk({ map, npc }, d.talks.length ? d.talks.at(-1).index + 1 : undefined)) }, 'Paste'),
        d.talks.length > 1 && h('button.quiet', { onclick: () => { const all = [...root.querySelectorAll('.quest-talk')], open = !all.every(x => x.open); for (const x of all) x.open = open; } }, 'Unfold all')),
      npc === NO_NPC && h('p.muted', {}, 'Quests here start and end in the quest window, without an NPC.'),
      d.talks.length ? h('p.muted', {}, 'The game shows the first conversation whose conditions are met, so the order matters.') : h('p.empty', {}, 'This NPC says nothing on this map.'),
      d.talks.map(t => talkCard(d, t, { siblings: d.talks })),
    ]));
  }
  root.addEventListener('talkfailed', draw);
  const off = on('change', () => { if (root.isConnected) draw(); });
  root.dispose = off;
  root.ready = draw();
  return root;
}
function placeList() {
  const list = h('div.scroll.grow'), search = h('input.grow', { type: 'search', placeholder: 'Map or NPC', 'aria-label': 'Filter', oninput: debounce(() => draw(), 80) });
  let places = [], current = '';
  const root = h('div', { style: { display: 'contents' } }, h('div.bar', {}, search, h('button.quiet', { type: 'button', title: 'Let another NPC talk', onclick: () => attempt(async () => {
    const at = await askPlace('Which NPC should talk?', { label: 'Add' });
    if (!at) return;
    if (!places.some(p => p.map === at.map && p.npc === at.npc)) await edit(TALKS, { op: 'insert', table: 'talks', records: [{ values: at }] }, `Add a talk to ${npcName(at.npc)}`);
    location.hash = talkUrl(at.map, at.npc);
  }) }, 'Add')), list);
  function draw() {
    const q = search.value.trim().toLowerCase(), byMap = new Map();
    for (const p of places) if (!q || `${mapName(p.map)} ${npcName(p.npc)}`.toLowerCase().includes(q) || String(p.map) === q || String(p.npc) === q) byMap.set(p.map, [...(byMap.get(p.map) ?? []), p]);
    clear(list, byMap.size ? [...byMap].sort((a, b) => mapName(a[0]).localeCompare(mapName(b[0]), 'en', { numeric: true })).map(([map, npcs]) => [h('div.quest-map', {}, mapName(map)), npcs.map(p => h('a.quest-place', { href: talkUrl(p.map, p.npc), class: `${p.map}/${p.npc}` === current ? 'on' : '' }, h('span', {}, npcName(p.npc)), h('span.muted', {}, p.quests ? plural(p.quests, 'quest') : '')))]) : h('p.empty', {}, 'Nothing matches the filter.'));
  }
  const load = async () => { places = await get('dialogue-places'); draw(); };
  const off = on('change', () => { if (root.isConnected) attempt(load); });
  root.dispose = off;
  root.show = async (map, npc) => { current = `${map}/${npc}`; if (!places.length) await load(); else draw(); list.querySelector('.on')?.scrollIntoView({ block: 'nearest' }); };
  root.ready = load();
  return root;
}

export default {
  id: 'quests', title: 'Quests', order: 40,
  async mount(el, params) {
    const side = h('div.side'), main = h('div.main'), tabs = h('div.tabs'), body = h('div', { style: { display: 'contents' } });
    side.append(tabs, body);
    el.append(h('style', {}, css), h('div.split', { style: { gridTemplateColumns: 'minmax(300px, 400px) minmax(0, 1fr)' } }, side, main));
    if (innerWidth <= 800) el.lastChild.style.gridTemplateColumns = '';
    let mode = null, list = null, page = null, bad = new Set(), lastQuest = '#/quests', lastTalk = '#/quests/talk';
    const go = id => { location.hash = id === null ? '#/quests' : routes.quest(id); };
    const loadBad = async () => { bad = new Set((await get('quests')).filter(q => q.problems).map(q => q.id)); };
    const off = on('change', () => { if (mode === 'quests' && el.isConnected) loadBad().catch(() => {}); });

    function questList() {
      const only = h('select', { 'aria-label': 'Show', onchange: () => attempt(async () => { await loadBad(); await grid.reload(); }) }, h('option', { value: '' }, 'All quests'), h('option', { value: '1' }, 'With problems'));
      const idOf = hex => parseInt(hex.slice(2, 4) + hex.slice(0, 2), 16);
      const grid = recordGrid({
        path: DEFS, table: 'records', format: 'quests', nameLabel: 'Title', columns: [{ name: 'level', label: 'Level', width: '44px', num: true }, { name: 'npc', label: 'Starts at', width: '110px', render: v => npcName(v) }],
        toolbar: [only], filter: r => !only.value || bad.has(r.key), onopen: r => r && go(r.key),
        confirmDelete: async rows => { const ids = rows.map(r => r.key); if (await deleteQuests(ids) && ids.includes(page?.questId)) go(null); return false; },
        // copies take their talks and rewards along, so the server makes them
        prepare: async (records, why) => {
          let quests = records.map(r => ({ from: r.hex && idOf(r.hex) }));
          if (why === 'add') { const v = await askNewQuest(); if (!v) return null; quests = [v]; }
          const { ids } = await post('quest-add', { quests });
          go(ids[0]);
          return null;
        },
      });
      return grid;
    }
    function setMode(next) {
      if (mode === next) return;
      mode = next;
      list?.dispose?.();
      list = mode === 'quests' ? questList() : placeList();
      clear(body, list);
      clear(tabs, h('button', { class: mode === 'quests' ? 'on' : '', onclick: () => { location.hash = lastQuest; } }, 'Quests'), h('button', { class: mode === 'talk' ? 'on' : '', onclick: () => { location.hash = lastTalk; } }, 'Dialogues'));
    }
    function show(next, id = null) {
      page?.dispose();
      page = next;
      if (page) page.questId = id;
      clear(main, page ?? h('div.empty', {}, mode === 'quests' ? h('p', {}, 'Choose a quest to see its goals, rewards and dialogues. Add makes a new one with everything it needs.') : h('p', {}, 'Choose an NPC to read and change what it says.')));
      main.scrollTop = 0;
    }
    async function update(params) {
      if (params[0] === 'talk') {
        setMode('talk');
        lastTalk = `#/quests/${params.join('/')}`;
        if (params.length < 3) { await list.ready; return show(null); }
        show(dialoguePage(+params[1], +params[2]));
        await Promise.all([list.show(+params[1], +params[2]), page.ready]);
        return;
      }
      setMode('quests');
      lastQuest = `#/quests/${params.join('/')}`;
      await list.ready;
      if (!params[0]) return show(null);
      const id = +params[0];
      if (!list.rows.some(r => r.key === id)) await list.reload();
      list.reveal(id);
      if (page?.questId !== id) show(questPage(id, { go }), id);
      await page.ready;
    }
    await update(params);
    return { update, dispose: () => { off(); page?.dispose(); list?.dispose?.(); } };
  },
};
