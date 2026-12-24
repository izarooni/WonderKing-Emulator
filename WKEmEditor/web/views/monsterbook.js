// Monster book: the cards of each monster with their pictures, texts and items.
import { get, linkTo, nameOf, on, picUrl } from '../core/api.js';
import { recordForm } from '../core/form.js';
import { recordGrid } from '../core/grid.js';
import { replaceButton } from '../core/image-edit.js';
import { attempt, clear, h } from '../core/ui.js';

const PATH = 'value/MonsterBook/CollectionClientData.ccb', TABLE = 'records', KEYS = ['card1', 'card2', 'card3', 'card4'];
const pathOf = file => `picdata/MonsterBook/${file}`;

/** The part of a picture a card uses */
function cardPicture(v, k) {
  const [x, y, w, ht] = ['X', 'Y', 'Width', 'Height'].map(p => v[k + p]), file = v[`${k}File`];
  if (!file || w <= 0 || ht <= 0) return h('p.muted', {}, 'No picture');
  const missing = h('p.warn', { hidden: true }, `${file} doesn't exist`);
  const img = h('img', { src: picUrl(pathOf(file)), alt: '', draggable: false, style: { position: 'absolute', left: `${-x}px`, top: `${-y}px`, maxWidth: 'none' }, onerror: () => { box.hidden = true; missing.hidden = false; } });
  const box = h('div.checker', { style: { position: 'relative', overflow: 'hidden', width: `${w}px`, height: `${ht}px`, maxWidth: '100%', borderRadius: '6px' } }, img);
  return h('div', {}, box, missing);
}

export default {
  id: 'monsterbook', title: 'Monster book', order: 50,
  async mount(el, params) {
    const main = h('div.main');
    let open = null, turn = 0;
    const cards = h('div.row', { style: { alignItems: 'flex-start', gap: '16px' } });
    async function drawCards() {
      if (!open) return;
      const mine = ++turn, { values: v } = await get('row', { path: PATH, table: TABLE, index: open.index });
      if (mine !== turn) return;
      clear(cards, [KEYS[3], ...KEYS.slice(0, 3)].map(k => {
        const npc = k === 'card4', id = npc ? v.card4Npc : v[`${k}Item`], type = npc ? 'npc' : 'item', name = nameOf(type, id) || `${type} ${id}`, link = linkTo(type, id);
        const file = v[`${k}File`], region = { path: pathOf(file), x: v[`${k}X`], y: v[`${k}Y`], w: v[`${k}Width`], h: v[`${k}Height`] };
        return h('div.col', { style: { maxWidth: '100%' } }, h('strong', {}, npc ? 'Large picture' : `Card ${k.slice(4)}`), cardPicture(v, k), link ? h('a', { href: link }, name) : h('span', {}, name), file && replaceButton(region));
      }));
    }
    function show(row, push = true) {
      if (row && open?.index === row.index && main.firstChild) return;
      open = row;
      main.querySelectorAll('.form').forEach(f => f.dispose());
      if (!row) return void clear(main, h('p.empty', {}, 'Choose a monster on the left.'));
      if (push) history.replaceState(null, '', `#/monsterbook/${row.key}`);
      const link = linkTo('npc', row.key);
      clear(cards);
      clear(main, h('div.pad.col', { style: { gap: '18px' } }, h('div.row', {}, h('h2', {}, row.label || 'No name'), link && h('a', { href: link }, 'Open the monster')), cards, recordForm({ path: PATH, table: TABLE, index: row.index })));
      attempt(drawCards);
    }
    const grid = recordGrid({
      path: PATH, table: TABLE, format: 'monsterbook', keyLabel: 'NPC',
      columns: [{ name: 'page', label: 'Page', width: '44px', num: true }, { name: 'cash', label: 'Book', width: '64px', render: v => v ? 'Mall' : 'Normal' }], onopen: r => show(r),
    });
    el.append(h('div.split', {}, h('div.side', {}, grid), main));
    const off = on('change', () => attempt(async () => {
      if (!open) return;
      await grid.reload();
      const now = grid.rows.find(r => r.index === open.index);
      if (!now) return show(null);
      if (now.key !== open.key || now.label !== open.label) { open = null; show(now); } else await drawCards();
    }));
    await grid.ready;
    const go = key => { const r = key !== undefined && grid.reveal(key) || grid.rows[0]; if (r) { grid.reveal(r.key); show(r, false); } else show(null); };
    go(params[0]);
    return { update: p => go(p[0]), dispose: off };
  },
};
