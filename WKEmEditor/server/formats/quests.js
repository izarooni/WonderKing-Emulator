// Quests are spread over three files:
//   SubSct2.dat          definitions: title, description, goals, requirements [00435480]
//   SubSct1.dat          what NPCs say, for each map. The talk that offers a quest repeats the definition and adds the rewards [00439070]
//   MissionGiftData.dat  rewards once more, and the limits [00432CD0]
// server/api/quests.js keeps them in step. SubSct3 and SubSct4 are the same for the part-time jobs.
import zlib from 'node:zlib';
import { UserError, encodeText, readString, writeNumber, writeString } from '../binary.js';
import { splitRecords } from '../schema.js';

const MAX_INFLATED = 1000000; // the buffer of the client
const pack = b => zlib.deflateSync(b, { level: 9 });
function unpack(b, what) {
  try { return zlib.inflateSync(b); } catch { throw new UserError(`${what} is damaged, it can't be decompressed`); }
}
const checkSize = (b, what) => { if (b.length > MAX_INFLATED) throw new UserError(`${what} is too long: ${b.length} bytes, the game has room for ${MAX_INFLATED}`); return b; };
const sameInflated = (a, b) => unpack(a, 'the original').equals(unpack(b, 'the new file'));

// Jobs.java
export const JOBS = ['Any', 'Swordsman', 'Mage', 'Thief', 'Scout', 'Warrior', 'Knight', 'Priest', 'Wizard', 'Rogue', 'Ninja', 'Archer', 'Gunner', 'Berserker', 'Paladin', 'Saint', 'Warlock', 'Knave', 'Assassin',
  'Gunslinger', 'Ranger', 'Juggernaut', 'Temple Knight', 'Exorcist', 'Necromancer', 'Raider', 'Nightstalker', 'Sharpshooter', 'Beast Keeper'];
const ADVANCEMENTS = ['None', 'First', 'Second', 'Third'];

const f = (name, label, off, type, more) => ({ name, label, off, type, ...more });
/** Eight ids followed by eight counts */
const stacks = (name, label, off, ref, more) => ({
  name, label, type: 'list', max: 8, ...more, columns: [
    { name: 'id', label: ref === 'npc' ? 'Monster' : 'Item', off, type: 'u16', ref }, { name: 'count', label: 'Count', off: off + 16, type: 'u16', default: 1 },
  ],
});
/** The byte at off tells whether, or how often, there's something at the other place */
const count8 = (rec, off) => { let n = 0; for (let i = 0; i < 8; i++) if (rec.readUInt16LE(off + i * 2)) n++; return n; };

// ---- SubSct2.dat
const DEFINITION = 690;
/** Also used by SubSct4.dat, whose records begin with the NPC: there everything up to the choices is 2 bytes later */
const definitionStart = d => [
  f('title', 'Title', 2 + d, 'str', { len: 41 }),
  f('description', 'Description', 43 + d, 'str', { len: 35, array: 15, first: 1, group: 'Description', help: 'The first empty line ends the text' }),
];
const goals = d => [
  stacks('items', 'Items to bring', 574 + d, 'item', { group: 'Goals' }),
  stacks('kills', 'Monsters to defeat', 606 + d, 'npc', { group: 'Goals' }),
  f('deliverItem', 'Item to deliver', 572 + d, 'u16', { ref: 'item', group: 'Goals', help: 'The player gets it with the quest and brings it to the NPC that completes it' }),
];
/** Counts them at 686. The number is wrong for one quest, so it stays as it is unless the list changes */
function setPrerequisites(rec, ids) {
  if (!Array.isArray(ids) || ids.length !== 5) throw new UserError('Quests to complete before: needs 5 values');
  if (ids.every((id, i) => rec.readUInt16LE(676 + i * 2) === +id)) return;
  ids.forEach((id, i) => writeNumber('u16', rec, 676 + i * 2, id, 'Quests to complete before'));
  rec[686] = ids.filter(id => +id).length;
}
const definitions = {
  id: 'quests', title: 'Quests', category: 'Quests', match: 'value/SubSct2.dat', names: { type: 'quest' }, sameContent: sameInflated,
  help: 'Title, description and goals. The quest list edits this file together with the dialogues and rewards.',
  tables: [{
    id: 'records', title: 'Quests', size: DEFINITION, key: 'id', label: 'title', columns: ['level', 'npc'], max: Math.floor((MAX_INFLATED - 2) / DEFINITION),
    fields: [
      f('id', 'Id', 0, 'u16'), ...definitionStart(0), ...goals(0),
      stacks('choices', 'Rewards to choose from', 638, 'item', { group: 'Goals', help: 'The player gets one of them' }),
      f('minLevel', 'Lowest level', 670, 'u16', { group: 'Requirements' }),
      f('level', 'Shown level', 672, 'u16', { group: 'Requirements', help: 'Only decides the text and its colour in the quest window' }),
      f('job', 'Job', 687, 'u8', { enum: JOBS, group: 'Requirements' }),
      f('requiredItem', 'Item the player must have', 688, 'u16', { ref: 'item', group: 'Requirements', help: 'It isn\'t taken away' }),
      f('prerequisites', 'Quests to complete before', 676, 'u16', { array: 5, first: 1, ref: 'quest', group: 'Requirements', set: setPrerequisites }),
      f('npc', 'NPC that offers it', 674, 'u16', { ref: 'npc' }),
      f('advancement', 'Job advancement', 570, 'u8', { enum: ADVANCEMENTS }),
      f('unk568', 'Number of items', 568, 'u8', { hidden: true, readonly: true }), f('unk569', 'Number of monsters', 569, 'u8', { hidden: true, readonly: true }),
      f('unk571', 'Number of choices', 571, 'u8', { hidden: true, readonly: true }), f('unk686', 'Number of quests before', 686, 'u8', { hidden: true, readonly: true }),
    ],
    normalize(rec, field) {
      if (field === 'items') rec[568] = count8(rec, 574);
      if (field === 'kills') rec[569] = count8(rec, 606);
      if (field === 'choices') rec[571] = count8(rec, 638);
    },
  }],
  parse(buf, path) {
    const b = unpack(buf, path);
    const n = b.length >= 2 ? b.readUInt16LE(0) : -1;
    if (b.length !== 2 + n * DEFINITION) throw new UserError(`${path}: ${b.length} bytes don't fit ${n} quests`);
    return { tables: { records: splitRecords(b, 2, n, DEFINITION) }, inflated: b, packed: buf };
  },
  build(doc) {
    const head = Buffer.alloc(2);
    head.writeUInt16LE(doc.tables.records.length);
    const b = checkSize(Buffer.concat([head, ...doc.tables.records]), 'The quest list');
    return b.equals(doc.inflated) ? doc.packed : pack(b);
  },
};

// ---- MissionGiftData.dat: rewards, then the mission maps in the same order. A record here is both joined
const MISSIONS = 16;
const giftFields = (limits, missions) => [
  f('quest', 'Quest', 0, 'u16', { ref: 'quest' }),
  f('zed', 'Zed', 4, 'i32', { group: 'Rewards' }), f('exp', 'Experience', 8, 'i32', { group: 'Rewards' }), f('skillPoints', 'Skill points', 12, 'u8', { group: 'Rewards' }),
  stacks('rewards', 'Items', 14, 'item', { group: 'Rewards' }), stacks('choices', 'One of these items', 46, 'item', { group: 'Rewards' }),
  ...limits,
  f('missions', 'Mission maps', missions, 'i32', { array: 4, first: 1, ref: 'map', group: 'Mission', help: 'The game uses only the first one' }),
  f('unk2', 'Unknown 2', 2, 'u16', { hidden: true }), f('unk13', 'Unknown 13', 13, 'u8', { hidden: true }),
];
const hitLimit = f('hitLimit', 'Hits the player may take', 78, 'u16', { group: 'Limits', help: '0 = no limit' });
const giftFile = (id, title, match, size, fields, help) => ({
  id, title, category: 'Quests', match, help,
  tables: [{ id: 'records', title: 'Quest rewards', size: size + MISSIONS, key: 'quest', label: (rec, i, ctx) => ctx.name('quest', rec.readUInt16LE(0)), columns: ['zed', 'exp'], fields }],
  parse(buf, path) {
    const n = buf.length >= 4 ? buf.readInt32LE(0) : -1;
    if (n < 0 || buf.length !== 4 + n * (size + MISSIONS)) throw new UserError(`${path}: ${buf.length} bytes don't fit ${n} records`);
    const a = splitRecords(buf, 4, n, size), b = splitRecords(buf, 4 + n * size, n, MISSIONS);
    return { tables: { records: a.map((r, i) => Buffer.concat([r, b[i]])) } };
  },
  build(doc) {
    const all = doc.tables.records, head = Buffer.alloc(4);
    head.writeInt32LE(all.length);
    return Buffer.concat([head, ...all.map(r => r.subarray(0, size)), ...all.map(r => r.subarray(size))]);
  },
});
const gifts = giftFile('questRewards', 'Quest rewards', 'value/MissionGiftData.dat', 92, giftFields([
  hitLimit,
  f('hours', 'Hours', 82, 'u16', { group: 'Limits' }), f('minutes', 'Minutes', 84, 'u16', { group: 'Limits' }), f('seconds', 'Seconds', 86, 'u16', { group: 'Limits' }),
  f('waits', 'The time must pass first', 88, 'u8', { flag: true, group: 'Limits', help: 'Without it the player has to finish within the time' }),
  // the three quests with a value have their seconds here instead of an NPC, but it works as the switch it is
  f('completeNpc', 'Only at an NPC', 90, 'u16', { group: 'Limits', help: '0 or 999: the quest can also be completed in the quest window. Any other number: only at the NPC' }),
  f('unk80', 'Unknown 80', 80, 'u8', { hidden: true }), f('unk81', 'Unknown 81', 81, 'u8', { hidden: true }), f('unk89', 'Unknown 89', 89, 'u8', { hidden: true }),
], 92), 'The game reads limits only from here. Rewards are repeated in the dialogue that offers the quest.');
const oldGifts = giftFile('questRewardsOld', 'Quest rewards (old version)', /^value\/MissionGiftData_?\d+\.dat$/i, 80, giftFields([hitLimit], 80), 'From an earlier version of the game. Neither the game nor the server reads it.');

// ---- SubSct1.dat
// Blocks of the inflated stream [004388D0]: 1 map { 2 npc { 3 talk { 4 page { 5 lines 6 7 answers 8 } 9 } 10 } 11 } 12
const blockSize = t => t === 1 || t === 2 ? 48 : t === 3 ? 300 : t >= 4 && t <= 12 ? 16 : t >= 0xA1 && t <= 0xA4 || t >= 0xB1 && t <= 0xB4 ? 96 : 0;
const DIRECTORY = 1024, CHUNKS = 2 + DIRECTORY * 12, MAX_CHILDREN = 1024;
const MARK = Object.fromEntries([5, 6, 7, 8, 9, 10, 12].map(t => [t, Buffer.from([t, ...Array(15).fill(0)])]));
export const TALK = 0xC0, OFFER = 0xC1;
export const LINE_LENGTH = 90, ANSWER_LENGTH = 90;
/** A record of the table "talks": u16 map, u16 npc, then block 3 and the blocks of its pages */
const P = 4, PAGES = P + 300;
export const isOffer = rec => rec[P + 1] === OFFER;

function* blocks(b, o, what) {
  while (o < b.length) {
    const n = blockSize(b[o]);
    if (!n || o + n > b.length) throw new UserError(`${what}: unknown block ${b[o]} at ${o}`);
    yield b.subarray(o, o + n);
    o += n;
  }
}
/** [{ number, lines: [{ text }], answers: [{ action, page, text }] }]. Lines which aren't text are { hex } */
export function readPages(rec) {
  const pages = [];
  let page;
  for (const b of blocks(rec, PAGES, 'talk')) {
    if (b[0] === 4) pages.push(page = { number: b[1], lines: [], answers: [] });
    else if (b[0] === 0xA1) page.lines.push({ text: readString(b, 5, 91) });
    else if (b[0] > 0xA1 && b[0] <= 0xA4) page.lines.push({ hex: b.toString('hex') });
    else if (b[0] >= 0xB1) page.answers.push({ action: b[0] - 0xB0, page: b[1], text: readString(b, 5, 91, 'cp949') });
  }
  return pages;
}
function writePages(rec, pages) {
  if (!Array.isArray(pages)) throw new UserError('Pages: expected a list');
  if (pages.length > 255) throw new UserError('Pages: the limit is 255');
  // blocks of the same place are reused, they may contain leftovers behind the text
  const old = [];
  for (const b of blocks(rec, PAGES, 'talk')) {
    if (b[0] === 4) old.push({ start: b, lines: [], answers: [] });
    else if (b[0] >= 0xB1) old.at(-1).answers.push(b);
    else if (b[0] >= 0xA1) old.at(-1).lines.push(b);
  }
  const out = [rec.subarray(0, PAGES)], numbers = new Set();
  pages.forEach((p, i) => {
    const number = p.number ?? i + 1, was = old[i];
    if (!Number.isInteger(number) || number < 0 || number > 255) throw new UserError(`Page ${number}: numbers go from 0 to 255`);
    if (numbers.has(number)) throw new UserError(`There are two pages with the number ${number}`);
    numbers.add(number);
    if ((p.lines ?? []).length > MAX_CHILDREN || (p.answers ?? []).length > MAX_CHILDREN) throw new UserError(`Page ${number} is too long`);
    const start = Buffer.from(was?.start ?? MARK[5]);
    start[0] = 4; start[1] = number;
    out.push(start, MARK[5]);
    (p.lines ?? []).forEach((l, n) => {
      if (l.hex !== undefined) {
        const b = Buffer.from(l.hex, 'hex');
        if (b.length !== 96 || b[0] < 0xA1 || b[0] > 0xA4) throw new UserError(`Page ${number}, line ${n + 1}: not a valid block`);
        return out.push(b);
      }
      const from = was?.lines[n], text = String(l.text ?? ''), name = `Page ${number}, line ${n + 1}`;
      if (from?.[0] === 0xA1 && readString(from, 5, 91) === text) return out.push(from);
      const b = Buffer.alloc(96);
      b[0] = 0xA1;
      const len = encodeText(text, undefined, name).length;
      writeString(b, 5, 91, text, undefined, name);
      b.fill(0xCD, 5 + len + 1);
      out.push(b);
    });
    out.push(MARK[6], MARK[7]);
    (p.answers ?? []).forEach((a, n) => {
      const name = `Page ${number}, answer ${n + 1}`;
      if (!(a.action >= 1 && a.action <= 4)) throw new UserError(`${name}: unknown action ${a.action}`);
      if (a.action === 1 && !pages.some((x, j) => (x.number ?? j + 1) === a.page)) throw new UserError(`${name}: there is no page ${a.page}`);
      const b = Buffer.from(was?.answers[n] ?? Buffer.alloc(96));
      b[0] = 0xB0 + a.action;
      b[1] = a.page ?? 0;
      writeString(b, 5, 91, a.text ?? '', 'cp949', name);
      out.push(b);
    });
    out.push(MARK[8], MARK[9]);
  });
  return Buffer.concat(out);
}

const where = [f('map', 'Map', 0, 'u16', { ref: 'map' }), f('npc', 'NPC', 2, 'u16', { ref: 'npc' })];
// a record can't grow in place, so set only remembers the pages and normalize returns the new record
const pages = { name: 'pages', label: 'Pages', type: 'pages', hidden: true, get: readPages, set: (rec, value) => { rec.nextPages = value; } };
const talkFields = [
  ...where,
  f('completes', 'Completes the quest', P + 5, 'u16', { ref: 'quest', group: 'Shown when', help: 'Shown when the goals of this quest are reached. The answer "Accept" then completes it' }),
  f('during', 'Quest in progress', P + 13, 'u16', { ref: 'quest', group: 'Shown when', help: 'Shown while the player has this quest' }),
  f('minLevel', 'Lowest level', P + 11, 'u16', { group: 'Shown when' }), f('maxLevel', 'Highest level', P + 17, 'u16', { group: 'Shown when', help: '0 = any' }),
  f('job', 'Job', P + 7, 'u8', { enum: JOBS, group: 'Shown when' }), f('skill', 'Learned skill', P + 9, 'u16', { ref: 'skill', group: 'Shown when' }),
  f('chance', 'Chance in percent', P + 15, 'u8', { group: 'Shown when', help: '0 = always' }),
  pages,
];
const GROUP_REPEATED = 'Same as in the quest list', GROUP_REWARDS = 'Rewards';
const offerFields = [
  ...where,
  f('quest', 'Quest', P + 5, 'u16', { ref: 'quest' }), f('title', 'Title', P + 7, 'str', { len: 41, group: GROUP_REPEATED }),
  f('level', 'Shown level', P + 51, 'u16', { group: GROUP_REPEATED }), f('minLevel', 'Lowest level', P + 67, 'u16', { group: GROUP_REPEATED }), f('job', 'Job', P + 63, 'u8', { enum: JOBS, group: GROUP_REPEATED }),
  f('prerequisites', 'Quests to complete before', P + 53, 'u16', { array: 5, first: 1, ref: 'quest', group: GROUP_REPEATED }),
  f('requiredItem', 'Item the player must have', P + 69, 'u16', { ref: 'item', group: GROUP_REPEATED }),
  stacks('items', 'Items to bring', P + 81, 'item', { group: GROUP_REPEATED }), stacks('kills', 'Monsters to defeat', P + 113, 'npc', { group: GROUP_REPEATED }),
  f('deliverItem', 'Item to deliver', P + 145, 'u16', { ref: 'item', group: GROUP_REPEATED }),
  f('finishNpc', 'NPC that completes it', P + 77, 'u16', { ref: 'npc' }), f('mission', 'Mission map', P + 147, 'u16', { ref: 'map', help: 'What clears the mission is in quests.ini of the server' }),
  f('zed', 'Zed', P + 205, 'i32', { group: GROUP_REWARDS }), f('exp', 'Experience', P + 209, 'i32', { group: GROUP_REWARDS }), f('skillPoints', 'Skill points', P + 201, 'u8', { group: GROUP_REWARDS }),
  stacks('rewards', 'Items', P + 169, 'item', { group: GROUP_REWARDS }), stacks('choices', 'One of these items', P + 215, 'item', { group: GROUP_REWARDS }),
  // the byte at 213 is a leftover without its flag
  { name: 'advancement', label: 'Job advancement', type: 'u8', enum: ADVANCEMENTS, group: GROUP_REWARDS, get: r => r[P + 167] ? r[P + 213] : 0,
    set: (r, v) => { if (!(v >= 0 && v <= 255)) throw new UserError(`Job advancement: ${v} is not valid`); if ((r[P + 167] ? r[P + 213] : 0) !== +v) { r[P + 167] = v ? 1 : 0; r[P + 213] = +v; } } },
  f('hitLimit', 'Hits the player may take', P + 263, 'u16', { group: 'Limits' }),
  f('hours', 'Hours', P + 267, 'u16', { group: 'Limits' }), f('minutes', 'Minutes', P + 269, 'u16', { group: 'Limits' }), f('seconds', 'Seconds', P + 271, 'u16', { group: 'Limits' }),
  f('waits', 'The time must pass first', P + 273, 'u8', { flag: true, group: 'Limits' }), f('completeNpc', 'NPC in the limits', P + 275, 'u16', { group: 'Limits', hidden: true }),
  f('unk48', 'Unknown 48', P + 48, 'u8', { hidden: true }), f('unk49', 'Unknown 49', P + 49, 'u8', { hidden: true }), f('unk71', 'Unknown 71', P + 71, 'u8', { hidden: true }),
  f('unk265', 'Unknown 265', P + 265, 'u8', { hidden: true }), f('unk266', 'Unknown 266', P + 266, 'u8', { hidden: true }),
  pages,
];
// flags of an offer: [flag, field, whether it's set]
const FLAGS = [
  [73, 'items', r => count8(r, P + 81)], [74, 'kills', r => count8(r, P + 113)], [75, 'deliverItem', r => r.readUInt16LE(P + 145)], [76, 'mission', r => r.readUInt16LE(P + 147)],
  [163, 'rewards', r => count8(r, P + 169)], [164, 'skillPoints', r => r[P + 201]], [165, 'zed', r => r.readInt32LE(P + 205)], [166, 'exp', r => r.readInt32LE(P + 209)], [168, 'choices', r => count8(r, P + 215)],
];
export function newTalk({ map, npc, kind = TALK, answers }) {
  const r = Buffer.alloc(PAGES);
  r.writeUInt16LE(map, 0); r.writeUInt16LE(npc, 2);
  r[P] = 3; r[P + 1] = kind;
  if (kind === OFFER) { r[P + 48] = 2; r[P + 71] = 1; }
  return writePages(r, [{ number: 1, lines: [{ text: '' }], answers: answers ?? [{ action: 4, page: 0, text: '2' }] }]);
}
export function describeTalk(rec, name) {
  const u = o => rec.readUInt16LE(P + o), quest = id => name('quest', id) || `quest ${id}`;
  return isOffer(rec) ? `Offers ${quest(u(5))}` : u(5) ? `Completes ${quest(u(5))}` : u(13) ? `During ${quest(u(13))}` : 'Greeting';
}
const talkBytes = r => r.subarray(P);
const dialogues = {
  id: 'dialogues', title: 'NPC dialogues', category: 'Quests', match: 'value/SubSct1.dat',
  help: 'What NPCs say. The first talk of an NPC whose conditions are met is shown. There must be exactly one offer for each quest.',
  tables: [{
    id: 'talks', title: 'Talks', max: 60000,
    key: (rec, i) => `${rec.readUInt16LE(0)}:${rec.readUInt16LE(2)}:${i}`,
    label: (rec, i, ctx) => `${ctx.name('npc', rec.readUInt16LE(2)) || `NPC ${rec.readUInt16LE(2)}`}: ${describeTalk(rec, ctx.name)}`,
    columns: ['map', 'npc'], fields: rec => isOffer(rec) ? offerFields : talkFields,
    create: all => newTalk(all.length ? { map: all.at(-1).readUInt16LE(0), npc: all.at(-1).readUInt16LE(2) } : { map: 999, npc: 999 }),
    normalize(rec, field) {
      if (field === 'pages') return writePages(rec, rec.nextPages);
      if (isOffer(rec)) for (const [flag, name, on] of FLAGS) if (field === name && !!rec[P + flag] !== !!on(rec)) rec[P + flag] = on(rec) ? 1 : 0;
    },
  }, {
    id: 'maps', title: 'Maps', size: 50, fixed: true, help: 'A map is added with its first talk and removed with its last one', key: rec => rec.readUInt16LE(7), label: 'name',
    fields: [
      f('map', 'Map', 7, 'u16', { ref: 'map', readonly: true }), f('name', 'Name in this file', 9, 'str', { len: 41, enc: 'cp949', help: 'The game doesn\'t show it' }),
      f('unk0', 'Upper half of the id', 0, 'u16', { hidden: true }),
    ],
  }],
  parse(buf, path) {
    const n = buf.length >= CHUNKS ? buf.readUInt16LE(0) : -1;
    if (n < 0 || n > DIRECTORY) throw new UserError(`${path} has no valid directory`);
    const talks = [], maps = [], chunks = new Map();
    for (let i = 0; i < n; i++) {
      const at = 2 + i * 12, map = buf.readUInt16LE(at), size = buf.readInt32LE(at + 4), off = buf.readInt32LE(at + 8);
      if (size < 0 || off < CHUNKS || off + size > buf.length) throw new UserError(`${path}: map ${map} is outside of the file`);
      const packed = buf.subarray(off, off + size), b = unpack(packed, `Map ${map}`);
      chunks.set(map, { inflated: b, packed });
      let npc = -1, talk = null;
      for (const k of blocks(b, 0, `Map ${map}`)) {
        const t = k[0];
        if (t === 1) maps.push(Buffer.concat([buf.subarray(at + 2, at + 4), k]));
        else if (t === 2) npc = k.readUInt16LE(5);
        else if (t === 3) {
          if (npc < 0) throw new UserError(`Map ${map}: a talk belongs to no NPC`);
          talk = [Buffer.alloc(P), k];
          talk[0].writeUInt16LE(map, 0); talk[0].writeUInt16LE(npc, 2);
        } else if (t === 10) { talks.push(Buffer.concat(talk)); talk = null; }
        else if (talk) talk.push(k);
      }
    }
    return { tables: { talks, maps }, chunks, head: buf.subarray(0, CHUNKS) };
  },
  build(doc, path, ctx) {
    const byMap = new Map(doc.tables.maps.map(m => [m.readUInt16LE(7), { start: m, npcs: new Map() }])), offers = new Map();
    for (const r of doc.tables.talks) {
      const map = r.readUInt16LE(0), npc = r.readUInt16LE(2);
      if (r.length < PAGES || r[P] !== 3) throw new UserError('This record is not a talk');
      if (isOffer(r)) {
        const q = r.readUInt16LE(P + 5);
        if (offers.has(q)) throw new UserError(`${ctx.name('quest', q) || `Quest ${q}`} already has an offer (map ${offers.get(q)}). There can be only one for each quest`);
        offers.set(q, map);
      }
      if (!byMap.has(map)) {
        const start = Buffer.alloc(50);
        start[2] = 1;
        start.writeUInt16LE(map, 7);
        encodeText((ctx.name('map', map) || `Map ${map}`).replace(/[^\x20-\x7e]/g, '')).subarray(0, 40).copy(start, 9);
        byMap.set(map, { start, npcs: new Map() });
      }
      const { npcs } = byMap.get(map);
      if (!npcs.has(npc)) npcs.set(npc, []);
      npcs.get(npc).push(r);
    }
    const used = [...byMap].filter(([, m]) => m.npcs.size);
    if (used.length > DIRECTORY) throw new UserError(`The limit is ${DIRECTORY} maps with dialogues`);
    const head = Buffer.from(doc.head), out = [head];
    head.writeUInt16LE(used.length, 0);
    let off = CHUNKS;
    used.forEach(([map, { start, npcs }], i) => {
      const parts = [start.subarray(2)];
      if (npcs.size > MAX_CHILDREN) throw new UserError(`Map ${map}: the limit is ${MAX_CHILDREN} NPCs`);
      for (const [npc, talks] of npcs) {
        if (talks.length > MAX_CHILDREN) throw new UserError(`NPC ${npc} on map ${map}: the limit is ${MAX_CHILDREN} talks`);
        const first = Buffer.alloc(48), last = Buffer.alloc(16);
        first[0] = 2; first.writeUInt16LE(npc, 5);
        last[0] = 11; last[1] = Math.min(255, talks.filter(isOffer).length); // number of quests that start here
        parts.push(first, ...talks.flatMap(r => [talkBytes(r), MARK[10]]), last);
      }
      parts.push(MARK[12]);
      const b = checkSize(Buffer.concat(parts), `The dialogue of map ${map}`), old = doc.chunks.get(map);
      const packed = old?.inflated.equals(b) ? old.packed : pack(b), at = 2 + i * 12;
      head.writeUInt16LE(map, at); start.copy(head, at + 2, 0, 2);
      head.writeInt32LE(packed.length, at + 4); head.writeInt32LE(off, at + 8);
      out.push(packed);
      off += packed.length;
    });
    return Buffer.concat(out);
  },
};

// ---- part-time jobs, SubSct4.dat: a date, then records like those of the quests
const JOB = 680;
const jobs = {
  id: 'partTimeJobs', title: 'Part-time jobs', category: 'Quests', match: 'client/SubSct4.dat', sameContent: sameInflated,
  help: 'Jobs which can be done again and again within a time limit. What the NPC says is in SubSct3.dat.',
  tables: [{
    id: 'records', title: 'Part-time jobs', size: JOB, key: 'id', label: 'title', columns: ['npc', 'level', 'minutes'], max: Math.floor((MAX_INFLATED - 4) / JOB),
    fields: [
      f('id', 'Id', 2, 'u16'), f('npc', 'NPC', 0, 'u16', { ref: 'npc' }), ...definitionStart(2), ...goals(2),
      f('level', 'Shown level', 672, 'u16', { group: 'Requirements' }), f('minLevel', 'Lowest level', 678, 'u16', { group: 'Requirements' }), f('minutes', 'Time in minutes', 674, 'u16', { group: 'Requirements' }),
      f('startHour', 'Available from (hour)', 676, 'u8', { group: 'Requirements' }), f('endHour', 'Available until (hour)', 677, 'u8', { group: 'Requirements', help: 'Always available if both hours are the same' }),
      f('unk570', 'Number of items', 570, 'u8', { hidden: true, readonly: true }), f('unk571', 'Number of monsters', 571, 'u8', { hidden: true, readonly: true }), f('unk572', 'Unknown 572', 572, 'u16', { hidden: true }),
      f('unk640', 'Unknown 640', 640, 'hex', { len: 32, hidden: true }),
    ],
    normalize(rec, field) { if (field === 'items') rec[570] = count8(rec, 576); if (field === 'kills') rec[571] = count8(rec, 608); },
  }],
  parse(buf, path) {
    const b = unpack(buf, path);
    if (b.length < 4 || (b.length - 4) % JOB) throw new UserError(`${path}: unexpected size ${b.length}`);
    return { tables: { records: splitRecords(b, 4, (b.length - 4) / JOB, JOB) }, inflated: b, packed: buf };
  },
  build(doc) {
    const b = checkSize(Buffer.concat([doc.inflated.subarray(0, 4), ...doc.tables.records]), 'The list of jobs');
    return b.equals(doc.inflated) ? doc.packed : pack(b);
  },
};

// SubSct3.dat: maps { npcs { talks { pages } } }, each with the number of its children at the end
const LINE = 72, LINES = 6, JOB_PAGE = LINE * 9, JOB_TALK = 260;
const jobPage = p => Array.from({ length: 9 }, (_, i) => {
  const o = P + JOB_TALK + p * JOB_PAGE + i * LINE, g = `Page ${p + 1}`;
  return i < LINES ? [f(`page${p + 1}Line${i + 1}`, `Line ${i + 1}`, o, 'str', { len: LINE, group: g, wide: true })]
    : [f(`page${p + 1}Answer${i - 5}`, `Answer ${i - 5}`, o, 'u8', { group: g, enum: { 0: 'None', 0xB1: 'Go to a page', 0xB2: 'Accept or complete', 0xB3: 'Nothing', 0xB4: 'Close' } }),
      f(`page${p + 1}Target${i - 5}`, `Page of answer ${i - 5}`, o + 1, 'u8', { group: g }), f(`page${p + 1}Text${i - 5}`, `Text of answer ${i - 5}`, o + 2, 'str', { len: LINE - 2, enc: 'cp949', group: g, hidden: true })];
}).flat();
const jobTalk = [
  f('map', 'Map', 0, 'u16', { ref: 'map' }), f('npc', 'NPC', 2, 'u16', { ref: 'npc' }),
  f('offers', 'Offers the job', P, 'u16', { help: '0 = a talk about a job the player already has' }),
];
const jobTalkFields = [...jobTalk, f('during', 'Job in progress', P + 2, 'u16'), f('completes', 'Completes the job', P + 4, 'u16'), f('chance', 'Chance in percent', P + 6, 'u16')];
const jobOfferFields = [...jobTalk,
  f('job', 'Job', P + 2, 'u16'), f('title', 'Title', P + 4, 'str', { len: 41, enc: 'cp949' }), f('level', 'Shown level', P + 46, 'u16'), f('minLevel', 'Lowest level', P + 48, 'u16'),
  f('jobNpc', 'NPC of the job', P + 52, 'u16', { ref: 'npc' }), f('minutes', 'Time in minutes', P + 54, 'u16'),
  stacks('items', 'Items to bring', P + 60, 'item'), stacks('kills', 'Monsters to defeat', P + 92, 'npc'),
  f('zed', 'Zed', P + 130, 'i32', { group: 'Rewards' }), f('exp', 'Experience', P + 134, 'i32', { group: 'Rewards' }), stacks('rewards', 'Items', P + 138, 'item', { group: 'Rewards' }),
  f('unk50', 'Unknown 50', P + 50, 'u16', { hidden: true }), f('unk56', 'Number of items', P + 56, 'u8', { hidden: true }), f('unk57', 'Number of monsters', P + 57, 'u8', { hidden: true }), f('unk58', 'Unknown 58', P + 58, 'u16', { hidden: true }),
  f('unk124', 'Unknown 124', P + 124, 'hex', { len: 6, hidden: true }), f('unk170', 'Unknown 170', P + 170, 'hex', { len: 88, hidden: true })];
const jobPlace = [f('map', 'Map', 0, 'u16', { ref: 'map' })];
const jobDialogues = {
  id: 'jobDialogues', title: 'Part-time job dialogues', category: 'Quests', match: 'client/SubSct3.dat', sameContent: sameInflated,
  tables: [{
    id: 'talks', title: 'Talks', key: (rec, i) => i, fields: rec => [...(rec.readUInt16LE(P) ? jobOfferFields : jobTalkFields), ...Array.from({ length: (rec.length - P - JOB_TALK) / JOB_PAGE }, (_, i) => jobPage(i)).flat()],
    label: (rec, i, ctx) => { const u = o => rec.readUInt16LE(P + o); return `${ctx.name('npc', rec.readUInt16LE(2))}: ${u(0) ? `Offers job ${u(0)}` : u(4) ? `Completes job ${u(4)}` : `During job ${u(2)}`}`; },
    normalize(rec, field) {
      if (!rec.readUInt16LE(P)) return;
      if (field === 'items') rec[P + 56] = count8(rec, P + 60);
      if (field === 'kills') rec[P + 57] = count8(rec, P + 92);
      if (field === 'rewards') { rec[P + 127] = count8(rec, P + 138) ? 1 : 0; rec[P + 128] = count8(rec, P + 138); }
    },
  }, {
    id: 'npcs', title: 'NPCs', size: 38, help: 'Every talk needs an NPC in this list', key: rec => rec.readUInt16LE(2), label: 'name',
    fields: [...jobPlace, f('npc', 'NPC', 2, 'u16', { ref: 'npc' }), f('name', 'Name in this file', 4, 'str', { len: 32, enc: 'cp949' }), f('unk36', 'Number of talks', 36, 'u16', { hidden: true, readonly: true })],
  }, {
    id: 'maps', title: 'Maps', size: 36, key: 'map', label: 'name', help: 'Every NPC needs its map in this list',
    fields: [...jobPlace, f('name', 'Name in this file', 2, 'str', { len: 32, enc: 'cp949' }), f('unk34', 'Number of NPCs', 34, 'u16', { hidden: true, readonly: true })],
  }],
  parse(buf, path) {
    const b = unpack(buf, path), tables = { talks: [], npcs: [], maps: [] };
    let o = 0;
    const take = n => { if (o + n > b.length) throw new UserError(`${path} is cut off`); return b.subarray(o, o += n); };
    const id = (...v) => { const r = Buffer.alloc(v.length * 2); v.forEach((x, i) => r.writeUInt16LE(x, i * 2)); return r; };
    for (let m = take(2).readUInt16LE(0); m > 0; m--) {
      const map = take(36), mapId = map.readUInt16LE(0);
      tables.maps.push(map);
      for (let n = map.readUInt16LE(34); n > 0; n--) {
        const npc = take(36);
        tables.npcs.push(Buffer.concat([id(mapId), npc]));
        for (let t = npc.readUInt16LE(34); t > 0; t--) {
          const talk = take(JOB_TALK);
          tables.talks.push(Buffer.concat([id(mapId, npc.readUInt16LE(0)), talk, take(talk.readUInt16LE(258) * JOB_PAGE)]));
        }
      }
    }
    if (o !== b.length) throw new UserError(`${path}: ${b.length - o} bytes are left over`);
    return { tables, inflated: b, packed: buf };
  },
  build(doc) {
    const { talks, npcs, maps } = doc.tables, head = Buffer.alloc(2), out = [head];
    const left = { talks: new Set(talks), npcs: new Set(npcs) };
    head.writeUInt16LE(maps.length);
    for (const m of maps) {
      const map = Buffer.from(m), here = npcs.filter(n => left.npcs.has(n) && n.readUInt16LE(0) === m.readUInt16LE(0));
      map.writeUInt16LE(here.length, 34);
      out.push(map);
      for (const n of here) {
        const npc = Buffer.from(n.subarray(2)), said = talks.filter(t => left.talks.has(t) && t.readUInt16LE(0) === n.readUInt16LE(0) && t.readUInt16LE(2) === n.readUInt16LE(2));
        left.npcs.delete(n);
        npc.writeUInt16LE(said.length, 34);
        out.push(npc);
        for (const t of said) {
          if (t.length < P + JOB_TALK || (t.length - P - JOB_TALK) % JOB_PAGE) throw new UserError('This record is not a talk about a job');
          left.talks.delete(t); out.push(t.subarray(P));
        }
      }
    }
    if (left.npcs.size) throw new UserError(`NPC ${[...left.npcs][0].readUInt16LE(2)} is on map ${[...left.npcs][0].readUInt16LE(0)}, which isn't in the list of maps`);
    if (left.talks.size) throw new UserError(`A talk belongs to NPC ${[...left.talks][0].readUInt16LE(2)} on map ${[...left.talks][0].readUInt16LE(0)}, which isn't in the list of NPCs`);
    const b = checkSize(Buffer.concat(out), 'The dialogue');
    return b.equals(doc.inflated) ? doc.packed : pack(b);
  },
};

export default [definitions, dialogues, gifts, oldGifts, jobs, jobDialogues];
