// Products of the cash shop (Item Mall): what is sold, for how much, and what is in packages and chests.
import { get, nameOf, on, setValues } from '../core/api.js';
import { attempt, clear, confirm, h } from '../core/ui.js';
import { recordGrid } from '../core/grid.js';
import { optionsOf, recordForm } from '../core/form.js';
import { iconThumb } from '../core/sprite.js';
import { pick } from '../core/picker.js';

const PATH = 'value/Client_BillingItemData.dat', TABLE = 'records', ITEMS = 'value/baseitemdata.dat';
const CSS = `
.mall { grid-template-columns: minmax(300px, 400px) minmax(0, 1fr) !important; }
.mall-body { display: grid; gap: 10px; padding: 14px 16px 32px; max-width: 1000px; } .mall-head { display: flex; gap: 14px; align-items: center; }
.mall-head .checker { border-radius: 6px; padding: 4px; line-height: 0; background-color: var(--raised); } .mall-notes { display: grid; gap: 6px; } .mall-notes:empty { display: none; }
@media (max-width: 800px) { .mall { grid-template-columns: minmax(0, 1fr) !important; } }`;
let category = '';

const itemIndex = async id => (await get('rows', { path: ITEMS, table: 'records', cols: 'cash', q: String(id) })).rows.find(r => r.key === id);
/** Asks for an item that isn't sold yet and makes it a paid item if necessary. Null when cancelled */
async function chooseItem(current) {
  const id = await pick('item', current);
  if (!id) return null;
  const { rows } = await get('rows', { path: PATH, table: TABLE, cols: 'item' }), other = rows.find(r => r.values.item === id);
  if (other) throw new Error(`${nameOf('item', id)} is already sold as product ${other.key}. The client allows every item only once.`);
  const item = await itemIndex(id);
  if (item && !item.values.cash && await confirm('Make it a paid item?', `${nameOf('item', id)} is a normal item. The server refuses to sell those in the cash shop.`, 'Make it a paid item', false)) {
    await setValues(ITEMS, 'records', item.index, { cash: 1 }, `${nameOf('item', id)}: paid item`);
  }
  return id;
}
async function prepare(records) {
  const { rows } = await get('rows', { path: PATH, table: TABLE }), used = new Set(rows.map(r => r.key)), out = [];
  if (records.length > 1) throw new Error('Copy one product at a time: every copy needs an item of its own');
  for (const r of records) {
    const item = await chooseItem();
    if (!item) return null;
    let id = 2001;
    while (used.has(id)) id++;
    used.add(id);
    out.push({ ...r, values: { ...r.values, id, item } });
  }
  return out;
}

export default {
  id: 'cashshop', title: 'Cash shop', order: 33,
  async mount(el, params) {
    const doc = await get('doc', { path: PATH }), categories = optionsOf(doc.tables[0].fields.find(f => f.name === 'category').enum), names = Object.fromEntries(categories), main = h('section.main');
    let shown = null;
    const url = r => `#/cashshop/${r.key}`;
    const grid = recordGrid({
      path: PATH, table: TABLE, format: 'cashShop', nameLabel: 'Item', prepare,
      columns: [{ name: 'category', label: 'Category', width: '110px', render: v => names[v] ?? String(v) }, { name: 'options', label: 'Price', width: '54px', num: true, render: v => v[0]?.price ?? '' }, { name: 'item', label: '', width: '0px', render: () => '' }],
      icon: r => iconThumb('item', r.values.item, 24), filter: r => category === '' || String(r.values.category) === category,
      onopen: r => { if (!r) show(null); else if (location.hash !== url(r)) location.hash = url(r); else show(r); },
    });
    const select = h('select.grow', { 'aria-label': 'Category', onchange: () => { category = select.value; grid.reload(); } }, h('option', { value: '' }, 'All categories'), categories.map(([v, t]) => h('option', { value: v, selected: String(v) === category }, t)));
    el.append(h('style', {}, CSS), h('div.split.mall', {}, h('aside.side', {}, h('div.bar', {}, select), grid), main));
    await grid.ready;
    function show(row) {
      if (row && shown?.key === row.key && shown.index === row.index && main.firstChild) return;
      for (const e of main.querySelectorAll('*')) e.dispose?.();
      shown = row;
      main.scrollTop = 0;
      clear(main, row ? productPage(row) : h('p.empty', {}, 'Choose a product. Up to 1023 are possible, and every item can be sold only once.'));
    }
    async function open([id]) {
      if (id !== undefined && !grid.rows.some(r => String(r.key) === id)) await grid.reload();
      const r = id !== undefined && grid.rows.find(x => String(x.key) === id);
      if (r) grid.reveal(id);
      show(r || null);
    }
    await open(params);
    return { update: open };
  },
};

function productPage(row) {
  const at = { path: PATH, table: TABLE, index: row.index }, head = h('header.mall-head'), notes = h('div.mall-notes');
  const page = h('div.mall-body', {}, head, notes, h('section.panel', {}, recordForm({ ...at, only: ['Product'] })), h('section.panel', {}, recordForm({ ...at, only: ['Prices'] })), h('section.panel', {}, recordForm({ ...at, only: ['Contents'] })));
  async function draw() {
    const { values: v } = await get('row', at), item = await itemIndex(v.item), name = nameOf('item', v.item) || `Item ${v.item}`;
    clear(head, h('div.checker', {}, iconThumb('item', v.item, 48)), h('div.col.grow', { style: { gap: '2px' } }, h('h2', {}, name), h('span.muted', {}, `Product ${v.id} · `, h('a', { href: `#/items/${v.item}` }, 'open the item'))),
      h('button', { type: 'button', onclick: () => attempt(async () => { const id = await chooseItem(v.item); if (id) await setValues(PATH, TABLE, at.index, { item: id }, `Product ${v.id}: item`); }) }, 'Sell another item…'));
    const until = new Date(v.discountYear, v.discountMonth - 1, v.discountDay, 23), warn = (...c) => h('div.panel.row', {}, h('span.warn', {}, ...c)), list = [];
    if (!item) list.push(warn('There is no item with this id.'));
    else if (!item.values.cash) list.push(h('div.panel.row', {}, h('span.warn.grow', {}, 'This is not a paid item, so the server doesn\'t sell it.'), h('button', { type: 'button', onclick: () => attempt(() => setValues(ITEMS, 'records', item.index, { cash: 1 }, `${name}: paid item`)) }, 'Make it a paid item')));
    if (!v.options.some(o => o.price > 0)) list.push(warn('Without a price nobody can buy it.'));
    if (v.discount && v.discountYear) list.push(h('div.panel', {}, until > new Date() ? `Until ${until.toLocaleDateString()} it costs ${v.options.map(o => Math.floor(o.price * (10 - v.discount) / 10 / 100) * 100).join(' / ')}.` : `The discount ended on ${until.toLocaleDateString()}.`));
    if (v.rewards.length) { const sum = v.rewards.reduce((n, r) => n + r.weight, 0); list.push(h('div.panel', {}, `The chances of the rewards add up to ${Math.round(sum * 100) / 100}.`, !v.isChest && h('span.warn', {}, ' Rewards only count if "Is a chest" is set.'))); }
    clear(notes, list);
  }
  const off = on('change', () => { if (page.isConnected) draw().catch(() => {}); });
  page.dispose = off;
  attempt(draw);
  return page;
}
