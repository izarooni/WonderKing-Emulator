// Adds the likely texture to server/data/ui-sheets.json for the windows extract-ui-sheets.py knows nothing about: those the
// client never loads, and those whose texture is loaded by another class. The pictures of a window fit exactly to
// edges on the right sheet, so every sheet is tried and the one with the best edges wins.
//   python tools/extract-ui-sheets.py <Load_dump.c> ../value server/data && node tools/guess-ui-sheets.mjs
import fs from 'node:fs';
import { loadConfig } from '../server/config.js';
import { Workspace } from '../server/workspace.js';
import { decode, pictureInfo } from '../server/images.js';
import layouts, { hasPicture } from '../server/formats/layouts.js';

const FILE = new URL('../server/data/ui-sheets.json', import.meta.url);
const ws = new Workspace(loadConfig()), known = JSON.parse(fs.readFileSync(FILE, 'utf8'));
const byPath = new Map(Object.entries(known).map(([k, v]) => [k.toLowerCase(), v]));
const slots = Object.values(JSON.parse(fs.readFileSync(new URL('../server/data/ui-slots.json', import.meta.url), 'utf8'))).flatMap(s => s.files);
const formats = Object.keys(JSON.parse(fs.readFileSync(new URL('../server/data/ui-formats.json', import.meta.url), 'utf8')));
const isSheet = new Set([...slots, ...formats].map(x => x.toLowerCase()));
const looksLike = /^picdata\/(\d_(interface|popup|uisource|warning|gameguide|charicterbrush|changejob|worldmap|xmas)|ui_|popuppvp\/popup|monsterbook\/monsterbook_ui|omi_|pz_mng|card_select|newhelp|base_guide|m_minimap)/i;
const sheets = ws.list().filter(f => (isSheet.has(f.path.toLowerCase()) || looksLike.test(f.path)) && !/effectpic|magicpic|mappic/i.test(f.path) && pictureInfo(f.path, f.size)?.width === 1024).map(f => f.path);

const drawn = (r, size, o = 0) => { const v = i => r.readInt16LE((o + i) * 2); return hasPicture({ srcX: v(0), srcY: v(1), x: v(3), y: v(4), w: v(5), h: v(6) }, size); };
/** Every picture of a layout as rectangles on a sheet */
function parts(path) {
  const { tables: t } = layouts.parse(ws.read(path), path), v = (r, i) => r.readInt16LE(i * 2), out = { window: [], buttons: [], groups: [], checks: [] };
  const w = t.window[0], size = { w: v(w, 4), h: v(w, 5) };
  if (v(w, 4) > 8 && v(w, 5) > 8) out.window.push([v(w, 0), v(w, 1), v(w, 4), v(w, 5)]);
  const states = (list, r, o) => { const [x, y, s, , , bw, bh] = Array.from({ length: 7 }, (_, i) => v(r, o + i)); if (bw > 3 && bh > 3 && drawn(r, size, o)) for (const n of [0, 1, 2]) list.push(s ? [x, y + n * bh, bw, bh] : [x + n * bw, y, bw, bh]); };
  t.buttons.forEach(r => states(out.buttons, r, 0));
  t.groups.forEach(r => { for (let i = 0; i < v(r, 0); i++) states(out.groups, r, 2 + i * 11); });
  t.checks.forEach(r => { if (v(r, 9) > 3) out.checks.push([v(r, 1), v(r, 2), v(r, 9), v(r, 10)], [v(r, 4), v(r, 5), v(r, 9), v(r, 10)]); });
  return out;
}
const near = (px, p, q) => Math.abs(px[p] - px[q]) + Math.abs(px[p + 1] - px[q + 1]) + Math.abs(px[p + 2] - px[q + 2]) < 48 && Math.abs(px[p + 3] - px[q + 3]) < 64;
/** Windows: every side of the frame has one colour, and the corners are round */
function scoreWindow(px, [x, y, w, h]) {
  if (x < 0 || y < 0 || x + w > 1024 || y + h > 1024) return 0;
  const side = (ax, ay, dx, dy, n) => {
    const mid = ((ay + dy * (n >> 1)) * 1024 + ax + dx * (n >> 1)) * 4;
    if (px[mid + 3] < 100) return 0;
    let same = 0, all = 0;
    for (let i = 14; i < n - 14; i += 2) { all++; if (near(px, mid, ((ay + dy * i) * 1024 + ax + dx * i) * 4)) same++; }
    return all ? (same / all) ** 2 : 0;
  };
  const sides = [side(x, y, 1, 0, w), side(x, y + h - 1, 1, 0, w), side(x, y, 0, 1, h), side(x + w - 1, y, 0, 1, h)];
  const corner = (cx, cy) => px[(cy * 1024 + cx) * 4 + 3] < 60 ? 1 : 0;
  const corners = corner(x, y) + corner(x + w - 1, y) + corner(x, y + h - 1) + corner(x + w - 1, y + h - 1);
  // a plain area has uniform sides too
  let busy = 0, all = 0;
  for (let j = 4; j < h - 4; j += 5) for (let i = 4; i < w - 9; i += 5) { all++; if (!near(px, ((y + j) * 1024 + x + i) * 4, ((y + j) * 1024 + x + i + 5) * 4)) busy++; }
  return (sides.reduce((n, v) => n + v, 0) / 4 * 0.6 + corners / 4 * 0.4) * (busy / Math.max(1, all) > 0.01 ? 1 : 0.4);
}
/** Buttons: the picture for the mouse over it has the same drawing in another brightness */
function scoreStates(px, [x, y, w, h], [x2, y2]) {
  if (x < 0 || y < 0 || Math.max(x, x2) + w > 1024 || Math.max(y, y2) + h > 1024) return 0;
  let n = 0, a = 0, b = 0, aa = 0, bb = 0, ab = 0, mask = 0, solid = 0;
  const step = Math.max(1, Math.min(w, h) >> 4);
  for (let j = 0; j < h; j += step) for (let i = 0; i < w; i += step) {
    const p = ((y + j) * 1024 + x + i) * 4, q = ((y2 + j) * 1024 + x2 + i) * 4, o = px[p + 3] > 60, o2 = px[q + 3] > 60;
    const l = o ? px[p] + px[p + 1] + px[p + 2] : 0, m = o2 ? px[q] + px[q + 1] + px[q + 2] : 0;
    n++; if (o === o2) mask++; if (o) solid++;
    a += l; b += m; aa += l * l; bb += m * m; ab += l * m;
  }
  const va = aa / n - (a / n) ** 2, vb = bb / n - (b / n) ** 2;
  if (solid / n < 0.2 || va < 60 || vb < 60) return 0;
  return Math.max(0, (ab / n - a / n * (b / n)) / Math.sqrt(va * vb)) * (mask / n) ** 2;
}
if (Object.values(known).some(e => 'used' in e)) throw new Error('Run extract-ui-sheets.py first, this only works on its result');
const files = ws.list().filter(f => layouts.match.some(m => m.test(f.path))).map(f => ({ path: f.path, parts: parts(f.path), p: {} }));
const STEP = { window: 1, buttons: 3, groups: 3, checks: 2 };
for (const s of sheets) {
  const b = ws.read(s), px = decode(b, pictureInfo(s, b.length));
  for (const f of files) for (const [k, list] of Object.entries(f.parts)) if (list.length) {
    // one score per element
    (f.p[k] ??= {})[s] = list.filter((r, i) => i % STEP[k] === 0).map((r, i) => k === 'window' ? scoreWindow(px, r) : scoreStates(px, r, list[i * STEP[k] + 1]));
  }
}
const real = new Map(sheets.map(s => [s.toLowerCase(), s])), avg = l => l.reduce((n, v) => n + v, 0) / l.length;
const COMMON = { 0: ['0_InterfaceSource_0_edit', '0_InterfaceSource_2_edit', '0_InterfaceSource_0', '0_Interfacepic_1', '1_UIsource_151'], 1: ['1_UIsource_151', '1_UIsource_148', '1_UIsource_135', '1_UIsource_170', '1_UIsource_159'] };
// Seen in the client or by eye
const AREA = n => ({ window: `0_worldmappic_${n}`, buttons: '1_UIsource_151', compass: true }), OVERVIEW = { window: '0_PopupWorldMap', buttons: 'ui_01_8b' };
const FIX = {
  ...Object.fromEntries([39, 57, 197, 222, 303].map(n => [`0_PopupWorldMap_${n}`, { ...AREA(n), used: true }])), // [00575AC0], [00576BD0]
  '0_PopupWorldMap_5': AREA(5),
  '0_PopupWorldMapAll': OVERVIEW, '0_PopupWorldMapAll_x': OVERVIEW, 'WorldMap/0_PopupWorldMapReForm': OVERVIEW,
  '1_PopupItemStore': { groups: '1_UIsource_151' }, '1_PopupInventoryItem': { window: '1_UIsource_150' }, '1_PopupCommunityParty_2': { window: '1_UIsource_149' },
  'PopupPVP/PopupPvPNpcTalk': { buttons: '1_UIsource_175' }, '1_PopupGuildLayer_1': { buttons: '1_UIsource_151' },
  '1_PopupQuestConvert_0': { window: '1_ChangeJobBack_147_8b' }, '1_PopupWonderTitle': { window: 'mine_back' }, 'MonsterBook/1_PopupMonsterBookBase': { window: 'MonsterBook/monsterbook_UI_01' },
  'MonsterBook/1_PopupMonsterBookCashRightMenu': { buttons: 'MonsterBook/monsterbook_UI_02' },
  '1_MainInterfaceMiniMap_0': { buttons: '1_UIsource_148' }, '1_PopupOmicuzi_0': { buttons: 'omi_UI_source_01_8b' },
  '1_PopupOmicuzi_1': { window: 'omi_UI_source_01_8b', buttons: 'omi_UI_source_01_8b' }, 'SkillUI/1_popup_skillbase_1': { window: '1_popup_skillbase' },
};
const out = {}, log = [];
let guesses = 0;
for (const f of files) {
  const e = byPath.get(f.path.toLowerCase()), r = out[f.path] = { ...e, used: !!e }, guessed = [];
  const { used, compass, ...fix } = FIX[f.path.slice(6, -4)] ?? {}, { tables: { buttons: buttonRecords, window: [w] } } = layouts.parse(ws.read(f.path), f.path);
  const size = { w: w.readInt16LE(8), h: w.readInt16LE(10) };
  if (used) r.used = true;
  for (const [k, v] of Object.entries(fix)) { r[k] = `picdata/${v}.dat`; if (k === 'buttons') delete r.byButton; }
  if (compass) r.byButton = { [buttonRecords.length - 1]: 'picdata/0_InterfaceSource_0_edit.dat' };
  const fullscreen = size.w >= 800 && size.h >= 600 && !w.readInt16LE(0) && !w.readInt16LE(2) && !fix.window;
  if (fullscreen) delete r.window;
  const old = /\/0_/.test(f.path), group = f.path.split('/').length > 2 ? f.path.split('/')[1].toLowerCase() : '';
  // sheets of the same generation and folder are more likely
  const bonus = s => (r.also?.some(a => a.toLowerCase() === s.toLowerCase()) ? 0.25 : 0) + (/\/0_/.test(s) === old ? 0.08 : 0) + (group && s.toLowerCase().includes(`/${group}/`) ? 0.15 : 0)
    - (!/\/(\d_|ui_)/i.test(s) && !(group && s.toLowerCase().includes(`/${group}/`)) ? 0.15 : 0);
  if (f.p.window && !fullscreen && !fix.window) {
    const [s, v] = Object.entries(f.p.window).map(([s, [v]]) => [s, v + bonus(s)]).sort((a, b) => b[1] - a[1])[0];
    const now = r.window && f.p.window[real.get(r.window.toLowerCase())]?.[0];
    if (!r.window ? v > 0.45 : now !== undefined && now < 0.55 && v >= 0.97) {
      if (r.window) log.push(`${f.path}: ${r.window} ${now.toFixed(2)} -> ${s} ${v.toFixed(2)}`);
      r.window = s; guessed.push('window');
    }
  }
  for (const k of ['buttons', 'groups', 'checks']) {
    if (!f.p[k]) continue;
    const near = [...new Set([r[k], r.buttons, r.window, ...r.also ?? [], ...COMMON[old ? 0 : 1].map(n => `picdata/${n}.dat`)].filter(Boolean).map(s => real.get(s.toLowerCase())).filter(Boolean))];
    const rank = near.map(s => [s, avg(f.p[k][s]) + (s === real.get(r.window?.toLowerCase()) ? 0.05 : 0) + bonus(s) / 2]).sort((a, b) => b[1] - a[1]);
    if (!r[k] && rank[0]?.[1] > 0.3) { r[k] = rank[0][0]; guessed.push(k); }
    if (k !== 'buttons' || !r.buttons) continue;
    const main = f.p.buttons[real.get(r.buttons.toLowerCase())];
    if (!main) continue;
    let n = 0;
    buttonRecords.forEach((b, i) => {
      const v = o => b.readInt16LE(o * 2);
      if (!(v(5) > 3 && v(6) > 3 && drawn(b, size))) { if (r.byButton) delete r.byButton[i]; return; }
      const at = n++, now = real.get(r.byButton?.[i]?.toLowerCase());
      if (now) { if (f.p.buttons[now][at] + 0.1 < main[at]) delete r.byButton[i]; return; }
      if (fix.buttons) return;
      const [s, p] = near.map(s => [s, f.p.buttons[s][at]]).sort((a, b) => b[1] - a[1])[0];
      if (p > 0.75 && p > main[at] + 0.25) { (r.byButton ??= {})[i] = s; if (!guessed.includes('byButton')) guessed.push('byButton'); }
    });
    if (r.byButton && !Object.keys(r.byButton).length) delete r.byButton;
  }
  delete r.also;
  guesses += guessed.length;
  if (guessed.length) r.guessed = guessed;
}
fs.writeFileSync(FILE, JSON.stringify(out, null, 1));
console.log(log.join('\n'));
const none = k => files.filter(f => f.parts[k].length && !out[f.path][k]).map(f => f.path.slice(6));
console.log(`${files.length} files, ${guesses} guesses. Without a sheet for the window: ${none('window').join(', ')}. For the buttons: ${none('buttons').join(', ')}`);
