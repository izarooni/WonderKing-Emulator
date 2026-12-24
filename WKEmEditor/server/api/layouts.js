// The windows of the interface with the sheets their pictures are on.
import fs from 'node:fs';
import { UserError } from '../binary.js';
import { pictureInfo } from '../images.js';
import format, { SECTIONS } from '../formats/layouts.js';

const SHEETS = JSON.parse(fs.readFileSync(new URL('../data/ui-sheets.json', import.meta.url), 'utf8'));
const byPath = new Map(Object.entries(SHEETS).map(([k, v]) => [k.toLowerCase(), v]));

const TAB_COLUMNS = format.tables.find(t => t.id === 'groups').fields.find(f => f.name === 'tabs').columns.map(({ name, label, type, enum: e, help }) => ({ name, label, type, enum: e, help }));

const GROUPS = [
  [/WorldMap|Teleport|Warp|Channel|MapGuide|Minimap/i, 'Maps and channels'], [/Login|Character(Select|Del|Create)|ServerSelect|CharicterCreate/i, 'Login and characters'],
  [/Cash|Gacha|Omicuzi|Present|WonderStone|CPet/i, 'Cash shop and gifts'], [/Guild/i, 'Guild'], [/Party/i, 'Party'], [/PvP/i, 'PvP'], [/Quest|Talk|Mission/i, 'Quests and NPCs'],
  [/Store|Shop|Basket|Business|Trust/i, 'Shops and trade'], [/XMas|Event|Puzzle|Attendance|CheckCard|Charm|LevelUp|WhiteDay|Joy/i, 'Events'],
  [/Mix|Cook|Enchant|Inchent|Combination/i, 'Crafting'], [/Skill/i, 'Skills'], [/Inventory|ItemTip|Item|PCInven/i, 'Items'], [/Pet|Pat(Info|Shop|_)/i, 'Pets'],
  [/Community|Friend|Chat|Shout|Note|OneAndOne/i, 'Community'], [/MonsterBook/i, 'Monster book'], [/Character|MyPlayer|PlayerInfo|PlayerLayer|Attractive|NickName|NameChange|SexChange/i, 'Character'],
  [/MainInterface|KeySetting|GameMenu|GameOver|GameRestart|Option|Help|Guide/i, 'Game screen and menus'],
];
const WORDS = { Charicter: 'character', Inventroy: 'inventory', Chating: 'chatting', Pat: 'pet', Alba: 'part time', Npc: 'NPC', NPC: 'NPC', Pvp: 'PvP', Hp: 'HP', Christmas: 'Christmas', Backup: 'warehouse', Inchent: 'enchant', Gage: 'gauge', Omicuzi: 'omikuji' };
/** 1_PopupItemStore_1 -> Item store 1 */
export function titleOf(path) {
  const name = path.split('/').pop().replace(/\.dat$/i, '').replace(/^\d_/, '').replace(/^Popup(?=[A-Z_\d])/i, '').replace(/^Pop(?=[A-Z])/, '');
  const words = name.replace(/PvP/gi, '_Pvp_').replace(/XMas/g, '_Christmas_').replace(/_x$/, '_large').replace(/_/g, ' ').replace(/([a-z\d])([A-Z])/g, '$1 $2').replace(/([A-Z]+)([A-Z][a-z])/g, '$1 $2').replace(/([a-z])(\d)/g, '$1 $2')
    .trim().split(/ +/).map(w => WORDS[w] ?? (/^[A-Z]{2,}$/.test(w) ? w : w.toLowerCase()));
  const s = words.join(' ').replace(/ 0$/, '');
  return s ? s[0].toUpperCase() + s.slice(1) : name;
}
export const groupOf = path => GROUPS.find(([r]) => r.test(path))?.[1] ?? 'Messages and others';

export default function (app) {
  const { ws, docs } = app;
  const layouts = () => ws.list().filter(f => docs.formatOf(f.path)?.id === 'layouts');

  // the world map has a window for every area, named by its town
  const nameOf = path => { const town = path.match(/\/\d_PopupWorldMap_([1-9]\d*)\.dat$/i)?.[1], n = town && docs.name('map', +town).replace(/^\d+_/, ''); return n ? `World map: ${n}` : titleOf(path); };

  app.get('/api/layouts', () => {
    const list = layouts().map(({ path }) => ({ path, title: nameOf(path), group: groupOf(path), used: !!byPath.get(path.toLowerCase())?.used }));
    // several files can have the same title, then the name of the file says which one it is
    const count = new Map();
    for (const w of list) count.set(w.title, (count.get(w.title) ?? 0) + 1);
    for (const w of list) if (count.get(w.title) > 1) w.same = true;
    return list;
  });

  /** All elements of a window at once: { window, buttons: [{ index, label, values, hex }], ..., sheets } */
  app.get('/api/layout', ({ query: { path } }) => {
    if (!path || docs.formatOf(path)?.id !== 'layouts') throw new UserError(`${path} is not a window`, 404);
    const known = byPath.get(path.toLowerCase()) ?? {};
    const rows = t => docs.rows(path, t, { cols: '*', hex: true }).rows;
    return { path, title: nameOf(path), used: !!known.used, sheets: known, window: rows('window')[0], tabColumns: TAB_COLUMNS, ...Object.fromEntries(SECTIONS.map(s => [s.id, rows(s.id)])) };
  });

  /** Pictures an element could be on */
  app.get('/api/layoutsheets', () => {
    const real = new Map(ws.list().map(f => [f.path.toLowerCase(), f])), out = new Set();
    for (const e of byPath.values()) for (const s of [e.window, e.buttons, e.groups, e.checks, ...Object.values(e.byButton ?? {})]) if (s && real.has(s.toLowerCase())) out.add(real.get(s.toLowerCase()).path);
    for (const f of real.values()) if (/^picdata\/([^/]*(ui_?source|interface|popup|_ui_)[^/]*|(popuppvp|monsterbook|newhelp)\/[^/]+)\.dat$/i.test(f.path) && pictureInfo(f.path, f.size)?.width >= 256) out.add(f.path);
    return [...out].sort((a, b) => a.localeCompare(b, 'en', { numeric: true }));
  });
}
