// basemagicdata.dat [004117B0]. Names are those of the client's tooltips [005FB000 - 00601700] and SkillFactory of the server.
import { UserError } from '../binary.js';
import { recordFile } from '../schema.js';
import { fillGaps, guardIds } from '../gaps.js';
import { ELEMENTS, ITEM_TYPES, JOBS } from './items.js';

export const LEVELS = 50, MAX_SKILL_ID = 799;
const LEVEL_NAMES = Array.from({ length: LEVELS }, (_, i) => String(i + 1));
const i32 = (group, off, name, label, more) => ({ name, label, off, type: 'i32', group, ...more });
/** One value for each level. part: which columns belong together in the table of the skills view */
const lv = (part, off, name, label, more) => ({ name, label, off, type: 'i32', array: LEVELS, names: LEVEL_NAMES, group: 'Levels', part, ...more });
const four = (part, off, name, label, more) => ELEMENTS.slice(1).map((e, i) => lv(part, off + i * 200, name + e, `${e} ${label}`, more));

const fields = [
  i32('General', 0, 'id', 'Id', { help: '1 to 799. Also decides the icon: 256 on each sheet, 16 in a row' }),
  { name: 'name', label: 'Name', off: 60, type: 'str', len: 20, group: 'General' },
  i32('General', 44, 'job', 'Class', { enum: JOBS }),
  i32('General', 640, 'maxLevel', 'Highest level', { help: '0 to 50', set(rec, v) { v = +v; if (!(Number.isInteger(v) && v >= 0 && v <= LEVELS)) throw new UserError(`Highest level: ${v} is outside 0 to ${LEVELS}`); rec.writeInt32LE(v, 640); } }),
  { name: 'description', label: 'Description', off: 80, type: 'str', len: 512, group: 'General', help: '^ starts a new line' },

  i32('How it works', 28, 'kind', 'Kind', { enum: { 0: 'Active', 1: 'Passive', 2: 'Basic attack', 4: '4' } }),
  i32('How it works', 32, 'effectKind', 'Effect', { enum: ['None', 'Buff', 'Debuff'] }),
  i32('How it works', 36, 'effectType', 'Effect type', { help: 'Number of the effect\'s behaviour in the client. 4 also moves the target' }),
  i32('How it works', 40, 'owner', 'Used by', { enum: ['Players', 'Pets', 'Monsters', 'Status effect'] }),
  i32('How it works', 628, 'target', 'Target', { enum: { 0: 'Self', 1: 'Party', 2: 'Self and party', 3: 'Enemies', 5: 'Enemies (5)', 6: '6' } }),
  i32('How it works', 19064, 'maxTargets', 'Most targets', { help: '0 for the default' }),
  i32('How it works', 632, 'weaponType', 'Weapon needed', { enum: { ...ITEM_TYPES, 0: 'None', 55: 'Any weapon' } }),
  i32('How it works', 17244, 'element', 'Element', { enum: ELEMENTS }),
  i32('How it works', 19048, 'boostedBy', 'Damage raised by', { ref: 'skill', help: 'Passive skill whose damage is added to this one' }),
  i32('How it works', 19596, 'notWhileJumping', 'Not while jumping', { flag: true }),
  { name: 'transformation', label: 'Transformation', off: 19804, type: 'u16', group: 'How it works', help: 'Not 0: turns the player into this look' },
  { name: 'wornItem', label: 'Item worn during the effect', off: 20768, type: 'u16', ref: 'item', group: 'How it works' },

  { name: 'requires', label: 'Skills to learn first', type: 'list', max: 3, group: 'Learning',
    columns: [{ name: 'skill', label: 'Skill', off: 592, type: 'i32', ref: 'skill' }, { name: 'level', label: 'Level', off: 604, type: 'i32', default: 1 }] },
  i32('Learning', 616, 'join1', 'First and second', { enum: ['And', 'Or'] }),
  i32('Learning', 620, 'join2', 'Second and third', { enum: ['And', 'Or'] }),

  lv('Learning', 14244, 'requiredLevel', 'Character level'), lv('Learning', 10644, 'skillPoints', 'Skill points'), lv('Learning', 10844, 'zedCost', 'Zed'),
  lv('Cost', 644, 'cooldown', 'Cooldown (s)'), lv('Cost', 12244, 'mpCost', 'MP'), lv('Cost', 12044, 'hpCost', 'HP'),
  lv('Cost', 12644, 'ammoType', 'Ammunition type', { enum: { ...ITEM_TYPES, 0: 'None', 58: '58' }, help: 'Type of the item that is used up' }),
  lv('Cost', 12444, 'ammoItem', 'Item used up', { ref: 'item' }), lv('Cost', 12844, 'ammoCost', 'Amount used up'),
  lv('Effect', 1244, 'duration', 'Duration (s)'), lv('Effect', 10244, 'effectTime', 'Time of effect (s)'), lv('Effect', 14044, 'chance', 'Chance %'),
  lv('Effect', 1644, 'chance2', 'Chance % (2)', { help: 'Also compared with a random number by the client' }), lv('Effect', 16244, 'placedLimit', 'Placed at once', { help: 'Only Land Mine has it' }),
  lv('Effect', 13044, 'percent', 'Bonuses in %', { flag: true, help: 'The bonuses of this level are percentages instead of amounts' }),
  lv('Attack', 9444, 'minSkillDamage', 'Damage, from'), lv('Attack', 9644, 'skillDamage', 'Damage, to'), lv('Attack', 9844, 'attack', 'Attack'), lv('Attack', 13244, 'magicAttack', 'Magic attack'),
  lv('Attack', 11644, 'criticalRate', 'Critical rate'), lv('Attack', 17648, 'criticalDamage', 'Critical damage'), lv('Attack', 11244, 'hitRate', 'Hit rate'), lv('Attack', 11444, 'hitRate2', 'Hit rate (2)'),
  lv('Attack', 17848, 'shots', 'Shots'), lv('Attack', 17044, 'range', 'Range'), lv('Attack', 16844, 'knockback', 'Knockback'),
  { ...lv('Attack', 19604, 'knockbackSpeed', 'Knockback speed'), type: 'u16', help: 'Knockback only happens if both numbers are set' },
  ...four('Element damage', 3244, 'bonus', 'bonus'), ...four('Element damage', 4044, 'minDamage', 'damage, from'), ...four('Element damage', 4844, 'maxDamage', 'damage, to'),
  lv('Stats', 2044, 'str', 'Str'), lv('Stats', 2244, 'dex', 'Dex'), lv('Stats', 2444, 'int', 'Int'), lv('Stats', 2644, 'vit', 'Vit'),
  lv('Stats', 2844, 'luk', 'Luk', { help: 'Position between the other stats, no skill has it' }), lv('Stats', 3044, 'wis', 'Wis'),
  lv('Stats', 15444, 'affectedStat', 'Stat it changes', { enum: ['All', 'Strength', 'Dexterity', 'Intelligence'] }), lv('Stats', 15644, 'statIncrease', 'Change of that stat'),
  { ...lv('Stats', 6444, 'speed', 'Moving speed'), type: 'f32' }, { ...lv('Stats', 6644, 'jump', 'Jump'), type: 'f32', help: '-100 for skills that stun' },
  lv('Defense', 10044, 'defense', 'Defense'), lv('Defense', 11044, 'evasion', 'Evasion'), ...four('Defense', 5644, 'resist', 'resistance'),
  lv('Defense', 18248, 'ignoredHits', 'Hits ignored'), lv('Defense', 18448, 'damageReduction', 'Damage reduced %'), lv('Defense', 16044, 'reflected', 'Damage reflected'),
  lv('HP and MP', 8044, 'heal', 'HP healed'), lv('HP and MP', 8244, 'healMp', 'MP restored'), lv('HP and MP', 8644, 'maxHp', 'Max HP'), lv('HP and MP', 8844, 'maxMp', 'Max MP'),
  lv('HP and MP', 9044, 'maxHp2', 'Max HP (2)'), lv('HP and MP', 9244, 'maxMp2', 'Max MP (2)'),
  lv('HP and MP', 6844, 'hpRecovery', 'HP recovery'), lv('HP and MP', 7044, 'hpRecoveryTime', 'HP recovery interval (s)', { help: 'Added to the time between two recoveries: Rest has -22' }),
  lv('HP and MP', 7244, 'mpRecovery', 'MP recovery'), lv('HP and MP', 7444, 'mpRecoveryTime', 'MP recovery interval (s)', { help: 'Added to the time between two recoveries: Rest has -25' }),
  lv('HP and MP', 14444, 'hpChange', 'HP change'), lv('HP and MP', 14844, 'hpChangeTime', 'HP change every (s)'), lv('HP and MP', 14644, 'mpChange', 'MP change'), lv('HP and MP', 15044, 'mpChangeTime', 'MP change every (s)'),
  lv('HP and MP', 17248, 'damageToMp', 'Damage to MP %'), lv('HP and MP', 17448, 'potionBonus', 'Potion bonus'),
  lv('Movement and looks', 13844, 'dashDistance', 'Dash distance'), lv('Movement and looks', 844, 'effectFrames', 'Effect shown (frames)', { help: '60 frames are a second' }),
  lv('Movement and looks', 18648, 'projectileLife', 'Projectile life (frames)', { help: '60 frames are a second' }), lv('Movement and looks', 18848, 'projectileSpeed', 'Projectile speed'),
  { ...lv('Movement and looks', 20320, 'effectScale', 'Effect scale'), type: 'f32', help: '1 is the original size, 0 the default' },
  { ...lv('Movement and looks', 20806, 'hits', 'Hits'), type: 'u8', help: 'Sent to the server with every use of the skill [00419700]. The meaning is a guess' },
  { ...lv('Movement and looks', 20856, 'hitTime', 'Within (s)'), type: 'f32', help: 'Sent to the server with every use of the skill [00419700]. The meaning is a guess' },
];
// the rest of the 200 byte blocks: one unknown number for each level
const known = new Set(fields.map(f => f.off));
for (const [from, to] of [[644, 17044], [17248, 18848]]) for (let o = from; o <= to; o += 200) {
  if (!known.has(o)) fields.push({ ...lv('Unknown', o, `unk${o}`, `Unknown ${o}`), hidden: true });
}

export default guardIds(recordFile({
  id: 'skills', title: 'Skills', category: 'Game data', match: 'value/basemagicdata.dat', version: 5, size: 21060, max: MAX_SKILL_ID,
  key: 'id', label: 'name', names: { type: 'skill' }, columns: ['job', 'kind', 'owner', 'maxLevel'],
  help: 'The client has room for ids 1 to 799 and 50 levels.',
  fields: fillGaps(21060, fields),
  blank(rec) { rec.write('New skill', 60, 'latin1'); rec.writeInt32LE(1, 640); },
}), { max: MAX_SKILL_ID, why: 'The game stops with an error if an id is used twice or above 799.' });
