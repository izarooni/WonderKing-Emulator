// NPCs and monsters, and the small files that go with them.
//
// basenpcstatdata.dat [00412290]: the client copies each 792 byte record to dword_8C9624[id], ids are below 1000.
// Addresses behind a field say where the client uses it. Fields marked "guess" are not used by the client; their meaning
// follows from the values, and the server may use them.
import { recordFile, splitRecords } from '../schema.js';
import { UserError, seal } from '../binary.js';

const i32 = (off, name, label, rest) => ({ name, label, off, type: 'i32', ...rest });
const f32 = (off, name, label, rest) => ({ name, label, off, type: 'f32', ...rest });
const group = (title, ...fields) => fields.map(f => ({ ...f, group: title }));
const unk = (...offs) => offs.map(off => i32(off, `unk${off}`, `Unknown ${off}`, { hidden: true, group: 'Unknown' }));

export const NPC_TYPES = {
  0: 'Passive monster', 1: 'Aggressive monster', 2: 'Shopkeeper', 3: 'Person', 4: 'Jump board', 5: 'Thorns', 6: 'Mission gate', 7: 'Breakable object',
  8: 'Warehouse keeper', 9: 'Attackable object', 10: 'Ambusher', 11: 'Untouchable', 12: 'Trap', 13: 'Teleporter', 14: 'Floresia', 15: 'Moon', 16: 'Sheep',
};
const elements = ['Fire', 'Water', 'Dark', 'Holy'];

const npcs = recordFile({
  id: 'npcs', title: 'NPCs and monsters', category: 'Game data', match: 'value/basenpcstatdata.dat', version: 7, size: 792,
  help: 'One record for every NPC, monster and object which can be placed on a map. Ids go up to 999.',
  key: 'id', label: 'name', names: { type: 'npc' }, columns: ['type', 'level', 'hp', 'exp', 'attackMin', 'attackMax', 'defense'], max: 999,
  fields: [
    ...group('General',
      { name: 'name', label: 'Name', off: 448, type: 'str', len: 20 },
      i32(4, 'id', 'Id', { help: 'Shops, quests and maps refer to it. Changing it doesn\'t change them.' }),
      i32(8, 'type', 'Type', { enum: NPC_TYPES, help: 'Aggressive monsters follow players they see, passive ones only after a hit [004910E0]. Shopkeepers open the shop window [005C5330]' }),
      i32(0, 'level', 'Level'),
      i32(776, 'rank', 'Rank', { enum: ['Normal', 'Boss', 'Raid boss', 'Special'], help: 'Decides the icon next to the name and the display of the health bar [004EAF70]. Level is shown as ??? for the bosses [00577E80]' }),
      i32(772, 'homeMap', 'Home map', { ref: 'map', help: 'Shown behind the name in the quest log [005A9850]' }),
      // the client replaces line breaks by spaces
      { name: 'talk', label: 'Speech bubble', off: 468, type: 'str', len: 256, newline: ' ', wide: true, help: 'Said now and then by everything except monsters [004885A0]' }),
    ...group('Health and rewards',
      i32(12, 'hp', 'HP'), i32(16, 'mp', 'MP'), i32(20, 'exp', 'Experience'),
      i32(52, 'hpRecovery', 'HP recovery', { help: 'Guess' }), i32(56, 'hpRecoveryTime', 'HP recovery time', { help: 'Guess: seconds' }),
      i32(60, 'mpRecovery', 'MP recovery', { help: 'Guess' }), i32(64, 'mpRecoveryTime', 'MP recovery time', { help: 'Guess: seconds' })),
    ...group('Attack',
      i32(116, 'attackMin', 'Attack, lowest'), i32(120, 'attackMax', 'Attack, highest'),
      i32(128, 'accuracy', 'Accuracy', { help: '[00487750]' }),
      i32(740, 'strongMin', 'Strong attack, lowest', { help: 'Used instead of the normal attack with the chance below [00455E70]' }), i32(744, 'strongMax', 'Strong attack, highest'),
      i32(748, 'strongChance', 'Strong attack chance %'),
      i32(760, 'element', 'Element', { enum: ['None', 'Fire', 'Water', 'Dark'], help: 'Always fits the element attacks below' }),
      { name: 'elementAttackMin', label: 'Element attack, lowest', off: 68, type: 'i32', array: 4, names: elements },
      { name: 'elementAttackMax', label: 'Element attack, highest', off: 84, type: 'i32', array: 4, names: elements },
      ...[[160, 172], [164, 176], [168, 180], [184, 188]].flatMap(([s, n], i) => [
        i32(s, `skill${i + 1}`, i < 3 ? `Skill ${i + 1}` : 'Close range skill', { ref: 'skill', help: i < 3 ? undefined : 'Guess: used next to the target' }),
        i32(n, `skillMode${i + 1}`, i < 3 ? `Skill ${i + 1} mode` : 'Close range mode', { help: 'Guess: 0 off, 1 or 2 how it is used' })]),
      i32(732, 'deathSkill', 'Skill on death', { ref: 'skill', help: 'Guess' }), i32(736, 'deathSkillMode', 'Skill on death mode', { help: 'Guess' })),
    ...group('Defense',
      i32(124, 'defense', 'Defense', { help: 'Subtracted from physical damage [00444090]' }),
      { name: 'elementDefense', label: 'Element defense', off: 100, type: 'i32', array: 4, names: elements, help: 'Subtracted from element damage. Negative values add damage [00444090]' },
      i32(132, 'evasion', 'Evasion', { help: 'Against attacks, compared with the hit rate of the player [0044C3B0]' }),
      i32(728, 'magicEvasion', 'Magic evasion', { help: 'Against magic [0044C3B0]' }),
      i32(136, 'criticalResist', 'Critical resistance', { help: 'Lowers the critical chance of the player [0044E4B0]' }),
      i32(724, 'protection', 'Protection', { enum: { 0: 'None', 1: 'Kind 1', 2: 'Can\'t be hit', 3: 'Kind 3' }, help: '[00443FF0]' }),
      i32(764, 'cutA', 'Damage reduction 1 %', { help: 'Guess: high for armoured monsters' }), i32(768, 'cutB', 'Damage reduction 2 %', { help: 'Guess: high for armoured monsters' }),
      i32(780, 'cutC', 'Damage reduction 3 %', { help: 'Guess: high for ghosts and magicians' })),
    ...group('Movement',
      f32(24, 'speed', 'Speed'), f32(28, 'jump', 'Jump speed'),
      i32(156, 'movement', 'Movement', { enum: { 0: 'Walks', 1: 'Walks and jumps', 2: 'Stands still', 3: 'Fixed to its spot', 4: 'Kind 4' }, help: '3 is placed at the middle of its area instead of the ground [004910E0, 0044F650]' }),
      i32(40, 'floatRange', 'Float range', { help: 'How far it moves up and down in the air [0048BBC0]' }), f32(48, 'floatTime', 'Float time', { help: 'Seconds for it [0048BBC0]' }),
      i32(32, 'waitMin', 'Wait, shortest', { help: 'Guess: seconds between movements' }), i32(36, 'waitMax', 'Wait, longest', { help: 'Guess' })),
    ...group('Drops',
      i32(192, 'moneyMin', 'Zed, lowest'), i32(196, 'moneyMax', 'Zed, highest'), i32(200, 'moneyChance', 'Zed chance %'),
      { name: 'drops', label: 'Items', type: 'list', max: 20, count: { off: 204, type: 'i32' }, columns: [
        { name: 'item', label: 'Item', off: 208, type: 'i32', ref: 'item' },
        { name: 'chance', label: 'Chance %', off: 288, type: 'i32' },
        { name: 'quantity', label: 'Amount', off: 368, type: 'i32', default: 1 }] }),
    ...group('Display',
      i32(784, 'icon', 'Icon above the head', { enum: { 0: 'None', 1: 'Weapons', 2: 'Armour', 3: 'Kind 3', 4: 'Cook', 5: 'Warehouse', 6: 'Kind 6', 7: 'Teleporter', 8: 'General store', 9: 'Kind 9', 10: 'Kind 10', 11: 'Kind 11', 12: 'Dozer', 13: 'Bozer' }, help: 'Also the icon on the minimap [00488F90, 004EAF70]' }),
      i32(756, 'talkPicture', 'Conversation picture', { min: 0, help: 'Number of picdata/npctalk_000.dat, 0 = none [005C5330]' }),
      { name: 'hideInMapInfo', label: 'Hide in the monster list of the map', off: 788, type: 'u8', flag: true, help: '[00413DE0]' },
      i32(752, 'turnsInto', 'Turns into', { ref: 'npc', help: 'Guess: only treasure boxes have it' })),
    ...unk(44, 140, 144, 148, 152),
    { name: 'unk789', label: 'Unknown 789', off: 789, type: 'u8', hidden: true, group: 'Unknown', help: 'Changes the shop window [00536870]. 0 for every NPC' },
    { name: 'unk790', label: 'Unknown 790', off: 790, type: 'u16', hidden: true, group: 'Unknown' },
  ],
});

/**
 * npcsoundcountdata.dat [004177xx]: { int32 npc, uint8 count }[] followed by the int32 sound ids of all of them. In the
 * editor a record has room for the most sounds the count allows, so all have one size.
 */
const MAX_SOUNDS = 255, SOUND_SIZE = 8 + MAX_SOUNDS * 4;
const sounds = {
  id: 'npcSounds', title: 'NPC sounds', category: 'Game data', match: 'value/npcsoundcountdata.dat',
  help: 'Which sounds an NPC or monster can make.',
  tables: [{
    id: 'records', title: 'NPC sounds', size: SOUND_SIZE, key: rec => rec.readInt32LE(0), label: (rec, i, ctx) => ctx.name('npc', rec.readInt32LE(0)), columns: ['npc'],
    fields: [{ name: 'npc', label: 'NPC', off: 0, type: 'i32', ref: 'npc' },
      { name: 'sounds', label: 'Sounds', type: 'list', max: MAX_SOUNDS, count: { off: 4, type: 'i32' }, columns: [{ name: 'sound', label: 'Sound number', off: 8, type: 'i32' }] }],
  }],
  parse(buf, path) {
    if (buf[4] !== 53) throw new UserError(`${path} has version ${buf[4]}, expected 53`);
    const count = buf.readInt32LE(5), records = [];
    let at = 9 + count * 5;
    for (let i = 0; i < count; i++) {
      const rec = Buffer.alloc(SOUND_SIZE), n = buf[9 + i * 5 + 4];
      if (at + n * 4 > buf.length) throw new UserError(`${path} is cut off`);
      buf.copy(rec, 0, 9 + i * 5, 9 + i * 5 + 4);
      rec.writeInt32LE(n, 4);
      buf.copy(rec, 8, at, at += n * 4);
      records.push(rec);
    }
    return { tables: { records }, tail: buf.subarray(at) };
  },
  build(doc) {
    const list = doc.tables.records, head = Buffer.alloc(9 + list.length * 5);
    head[4] = 53;
    head.writeInt32LE(list.length, 5);
    list.forEach((r, i) => { r.copy(head, 9 + i * 5, 0, 4); head[9 + i * 5 + 4] = r.readInt32LE(4); });
    return seal(Buffer.concat([head, ...list.map(r => r.subarray(8, 8 + r.readInt32LE(4) * 4)), doc.tail]));
  },
};

/**
 * npcrectdata.dat: { int32 npc, int32, int32 bytes of rectangles, uint8 count[40 actions][10 frames] }[] followed by all
 * rectangles, int32[4] each. In the editor each record holds its own rectangles with action and frame.
 */
const RECT_HEAD = 412, MAX_RECTS = 400, RECT_SIZE = 12 + MAX_RECTS * 24;
const rects = {
  id: 'npcRects', title: 'NPC extra hit areas', category: 'Game data', match: 'value/npcrectdata.dat',
  help: 'Further rectangles in which a frame can hit or be hit. Only large monsters have them.',
  tables: [{
    id: 'records', title: 'NPC extra hit areas', size: RECT_SIZE, key: rec => rec.readInt32LE(0), label: (rec, i, ctx) => ctx.name('npc', rec.readInt32LE(0)), columns: ['npc'],
    fields: [{ name: 'npc', label: 'NPC', off: 0, type: 'i32', ref: 'npc' }, i32(4, 'unk4', 'Unknown 4', { hidden: true }),
      { name: 'rects', label: 'Rectangles', type: 'list', max: MAX_RECTS, count: { off: 8, type: 'i32' }, columns:
        [['action', 'Action (0 to 39)'], ['frame', 'Frame (0 to 9)'], ['left', 'Left'], ['top', 'Top'], ['right', 'Right'], ['bottom', 'Bottom']].map(([name, label], i) => ({ name, label, off: 12 + i * 4, type: 'i32', stride: 24 })) }],
  }],
  parse(buf, path) {
    if (buf[4] !== 52) throw new UserError(`${path} has version ${buf[4]}, expected 52`);
    const count = buf.readInt32LE(5);
    let at = 9 + count * RECT_HEAD;
    const records = splitRecords(buf, 9, count, RECT_HEAD).map(head => {
      const rec = Buffer.alloc(RECT_SIZE);
      head.copy(rec, 0, 0, 8);
      let n = 0;
      for (let k = 0; k < 400; k++) for (let j = 0; j < head[12 + k]; j++, n++, at += 16) {
        if (n >= MAX_RECTS || at + 16 > buf.length) throw new UserError(`${path} is cut off`);
        rec.writeInt32LE(Math.floor(k / 10), 12 + n * 24);
        rec.writeInt32LE(k % 10, 16 + n * 24);
        buf.copy(rec, 20 + n * 24, at, at + 16);
      }
      rec.writeInt32LE(n, 8);
      return rec;
    });
    return { tables: { records }, tail: buf.subarray(at) };
  },
  build(doc) {
    const heads = [], bodies = [], start = Buffer.alloc(9);
    start[4] = 52;
    start.writeInt32LE(doc.tables.records.length, 5);
    for (const rec of doc.tables.records) {
      const head = Buffer.alloc(RECT_HEAD), n = rec.readInt32LE(8);
      rec.copy(head, 0, 0, 8);
      head.writeInt32LE(n * 16, 8);
      const all = Array.from({ length: n }, (_, i) => {
        const o = 12 + i * 24, action = rec.readInt32LE(o), frame = rec.readInt32LE(o + 4);
        if (action < 0 || action > 39 || frame < 0 || frame > 9) throw new UserError('Actions go from 0 to 39 and frames from 0 to 9');
        head[12 + action * 10 + frame]++;
        return { at: action * 10 + frame, data: rec.subarray(o + 8, o + 24) };
      });
      heads.push(head);
      bodies.push(...all.sort((a, b) => a.at - b.at).map(x => x.data)); // the file has them in this order
    }
    return seal(Buffer.concat([start, ...heads, ...bodies, doc.tail]));
  },
};

export default [npcs, sounds, rects];
