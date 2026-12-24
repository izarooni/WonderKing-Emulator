// What refers to an id: the "Used by" list, the question before deleting, and ids for new records.
import { get, linkTo, on } from './api.js';
import { confirm, h, toast } from './ui.js';
import { freeKeys } from './grid.js';

const TYPE_OF = { items: 'item', skills: 'skill', pets: 'pet', petWords: 'pet', npcs: 'npc', shops: 'npc', quests: 'quest' };
/** Page of the record that has the reference */
function linkOf(r) {
  if (r.format === 'cashShop') return `#/cashshop/${r.key}`;
  return (TYPE_OF[r.format] && linkTo(TYPE_OF[r.format], r.key)) || `#/files/${r.path.split('/').map(encodeURIComponent).join('/')}`;
}
const words = s => s.replace(/\..*$/, '').replace(/([A-Z])/g, ' $1').toLowerCase();

/** Element listing every record that uses the id. exclude(ref) hides some. oncount(n) is told the number */
export function usedBy(type, id, { oncount, exclude } = {}) {
  const root = h('div.col', {}, h('p.muted', {}, 'Looking through all files…'));
  let turn = 0;
  async function draw() {
    const mine = ++turn, refs = (await get('refs', { type, id })).filter(r => !exclude?.(r));
    if (mine !== turn) return;
    oncount?.(refs.length);
    const groups = Map.groupBy(refs, r => `${r.formatTitle}, ${words(r.field)}`);
    root.replaceChildren(...(refs.length ? [...groups].map(([title, list]) => h('div', {}, h('h4', { style: { marginBottom: '4px' } }, `${title} (${list.length})`),
      h('div.row', { style: { gap: '4px 6px' } }, list.slice(0, 200).map(r => h('a.chip', { href: linkOf(r), title: r.path, style: { textDecoration: 'none' } }, h('span.muted.num', {}, String(r.key)), r.label || r.path.split('/').pop())),
        list.length > 200 && h('span.muted', {}, `and ${list.length - 200} more`)))) : [h('p.muted', {}, 'No known file refers to it. The client itself may still use the id.')]));
  }
  const failed = e => root.replaceChildren(h('p.danger', {}, e.message));
  const off = on('change', () => { if (root.isConnected) draw().catch(failed); });
  root.dispose = () => { turn++; off(); };
  draw().catch(failed);
  return root;
}

/** For confirmDelete of recordGrid: asks when something still uses one of the ids */
export const askIfUsed = (type, noun) => async rows => {
  const ids = new Set(rows.map(r => r.key)), format = `${type}s`;
  const lists = await Promise.all(rows.slice(0, 100).map(r => get('refs', { type, id: r.key })));
  // references between records that are deleted together don't matter
  const used = rows.slice(0, 100).map((r, i) => ({ r, refs: lists[i].filter(x => !(x.format === format && ids.has(x.key))) })).filter(x => x.refs.length);
  if (!used.length && rows.length <= 100) return true;
  if (!used.length) return confirm(`Delete ${rows.length} ${noun}s?`, 'Other files may still use some of them.', 'Delete');
  const lines = used.slice(0, 6).map(({ r, refs }) => `${r.label || r.key}: ${[...Map.groupBy(refs, x => x.formatTitle)].map(([t, l]) => `${t} (${l.length})`).join(', ')}`);
  return confirm(`Delete although ${used.length === 1 ? 'it is' : `${used.length} of them are`} still used?`, h('span', { style: { whiteSpace: 'pre-line' } }, `${lines.join('\n')}${used.length > 6 ? `\nand ${used.length - 6} more` : ''}\n\nThe references stay and will point to nothing.`), 'Delete');
};

/** For prepare of recordGrid: copies get ids behind the last one, or free ones below when there is no room left. max: highest id the client can load */
export const newIds = (path, table, field, max) => async (records, why) => {
  if (why === 'add') return records; // a blank record already comes with one
  const taken = new Set((await get('rows', { path, table })).rows.map(r => +r.key)), last = Math.max(0, ...taken);
  let ids = Array.from({ length: Math.max(0, Math.min(records.length, max - last)) }, (_, i) => last + 1 + i);
  if (ids.length < records.length) ids = [...ids, ...await freeKeys(path, table, records.length - ids.length)].filter(i => i <= max);
  if (new Set(ids).size < records.length) throw new Error(`The client only has room for ids up to ${max}, and not enough of them are free`);
  toast(ids.length === 1 ? `New id ${ids[0]}` : `New ids ${ids[0]} to ${ids.at(-1)}`);
  return records.map((r, i) => ({ ...r, values: { ...r.values, [field]: ids[i] } }));
};
