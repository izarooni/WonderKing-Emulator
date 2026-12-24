// baseitemdata.dat [00415440]. Offsets come from the client's tooltips [005CB3D0 - 005CF000] and stat calculation [0046BFC0].
import { recordFile } from '../schema.js';
import { fillGaps, guardIds } from '../gaps.js';

export const ITEM_TYPES = {
  0: 'Nothing special', 1: 'One-handed sword', 2: 'One-handed axe or blunt', 3: 'Staff', 4: 'Bow', 5: 'Hat', 6: 'Shirt', 7: 'Gloves', 8: 'Pants', 9: 'Shoes',
  10: 'Cape or wings', 11: 'Belt', 12: 'Hair', 13: 'Face', 14: 'Earrings', 15: 'Necklace', 16: 'Bracelet', 17: 'Ring', 18: 'Glasses',
  19: 'Food', 20: 'Potion with an effect', 21: 'Scroll', 22: 'Arrow', 23: 'Ore or treasure', 24: 'Material', 26: 'Shield', 27: 'Ninja star', 28: 'Twin daggers',
  29: 'Land mount', 30: 'Air mount', 31: 'Bracer', 32: 'Bullet', 33: 'Machine gun', 34: 'Rifle', 35: 'Sniper rifle', 36: 'Shotgun', 37: 'Spirit bomb',
  38: 'Majeong bomb', 39: 'Elemental bomb', 40: 'Land mine', 41: 'HP or MP potion', 42: 'Fuel', 43: 'Event item', 44: 'Recipe collection book',
  45: 'Success rate up', 46: 'Recipe', 47: 'Mixer', 48: 'Cook book', 49: 'Cooking recipe', 50: 'Weapon stone', 51: 'Armor stone', 52: 'Set effect',
  53: 'Two-handed sword', 54: 'Two-handed axe or blunt', 55: 'Underwear', 56: 'Antidote', 57: 'Random box', 59: 'Personal store', 60: 'Level up',
  61: 'Guild creation', 62: 'Skill reset', 63: 'Stat reset', 64: 'Nickname change', 65: 'Teleport stone', 66: 'Channel microphone', 67: 'Server microphone',
  68: 'Bag plus (items)', 69: 'Bag plus (equipment)', 70: 'Warehouse plus', 72: 'Exp ticket', 73: 'Drop ticket', 77: 'Face paint or mask', 79: 'Broom',
  82: 'Pet', 83: 'Pet food', 84: 'Gacha stone', 85: 'Guardian stone', 86: 'Memory stone', 87: 'Special weapon stone', 93: 'Speech balloon', 94: 'Package',
  95: 'Store permit', 96: 'Pickaxe', 97: 'Moon signal', 98: 'Wonder stone', 99: 'Option stone (accessory)', 100: 'Monster card', 101: 'Gold pickaxe',
  102: 'Silver pickaxe', 103: 'Super pet food', 104: 'Super fuel', 105: 'Option stone (weapon)', 106: 'Option stone (armor)', 107: 'Raffle coin',
  108: 'Other', 109: 'Charm', 111: 'Gender change', 112: 'Artisan soul', 113: 'Quest scroll', 114: 'Mount box', 115: 'Chest',
};
/** Names of the character window [00541CB0] */
export const JOBS = ['Any', 'Swordsman', 'Mage', 'Thief', 'Scout', 'Warrior', 'Knight', 'Priest', 'Wizard', 'Rogue', 'Ninja', 'Archer', 'Gunner', 'Berserker', 'Paladin', 'Saint',
  'Warlock', 'Knave', 'Assassin', 'Gunslinger', 'Ranger', 'Juggernaut', 'Temple Knight', 'Exorcist', 'Necromancer', 'Raider', 'Nightstalker', 'Sharpshooter', 'Beast Keeper'];
export const ELEMENTS = ['None', 'Fire', 'Water', 'Dark', 'Holy'];
export const KINDS = { [-1]: 'None', 0: 'Weapon', 1: 'Armor', 2: 'Accessory', 3: 'Consumable', 4: 'Material', 5: 'Other', 6: 'Set effect' };
const SLOTS = { 0: 'Not worn', 1: 'Hat', 2: 'Shirt', 3: 'Weapon', 4: 'Gloves', 5: 'Pants', 6: 'Shoes', 7: '7 (potions)', 8: 'Earrings or glasses', 9: 'Necklace or face paint', 10: 'Ring',
  11: 'Bracelet', 12: 'Hair', 13: 'Face', 14: 'Cape or wings', 15: 'Shield', 16: 'Mount', 17: '17', 18: '18', 19: 'Charm' };
const jobs = (from, to) => ({ 0: 'Any', ...Object.fromEntries(JOBS.map((n, i) => [i, n]).filter(([i]) => i >= from && i <= to)) });

const i32 = (group, off, name, label, more) => ({ name, label, off, type: 'i32', group, ...more });
const flag = (group, off, name, label, help) => i32(group, off, name, label, { flag: true, help });
const four = (group, off, name, label, help) => i32(group, off, name, label, { array: 4, names: ELEMENTS.slice(1), help });

const fields = [
  i32('General', 0, 'id', 'Id', { help: '1 to 6499, the client has room for 6500 items' }),
  { name: 'name', label: 'Name', off: 408, type: 'str', len: 20, group: 'General' },
  i32('General', 4, 'kind', 'Kind', { enum: KINDS, help: 'Weapons, armor and accessories go to the equipment bag, the rest to the item bag' }),
  i32('General', 8, 'type', 'Type', { enum: ITEM_TYPES, help: 'What the item does when it is used and the type in its tooltip' }),
  { name: 'description', label: 'Description', off: 428, type: 'str', len: 256, group: 'General' },
  i32('General', 56, 'price', 'Price'),
  i32('General', 64, 'maxStack', 'Largest stack'),

  flag('Rules', 48, 'cash', 'Paid item', 'Goes to the cash bag. Only these can be sold in the cash shop'),
  flag('Rules', 68, 'noTrade', 'Can\'t be traded'),
  flag('Rules', 272, 'noSell', 'Can\'t be sold to an NPC'),
  flag('Rules', 276, 'noAgency', 'Can\'t be registered in the sales agency'),
  { name: 'questItem', label: 'Quest item', off: 924, type: 'u8', flag: true, group: 'Rules' },
  flag('Rules', 688, 'enchantable', 'Can be enchanted'),
  flag('Rules', 872, 'cashSpecial', 'Special cash equipment', 'The client uses other packets to wear it'),

  i32('Requirements', 80, 'level', 'Level'),
  i32('Requirements', 84, 'gender', 'Gender', { enum: ['Any', 'Male', 'Female'] }),
  i32('Requirements', 88, 'job1', 'Class', { enum: { ...jobs(1, 12), 14: JOBS[14], 19: JOBS[19], 10005: 'Nobody' }, covers: [[88, 4], [20, 4]],
    help: 'The file has it twice, both are changed', set(rec, v) { v = +v; if (rec.readInt32LE(20) === rec.readInt32LE(88)) rec.writeInt32LE(v, 20); rec.writeInt32LE(v, 88); } }),
  i32('Requirements', 24, 'job2', 'Second class', { enum: jobs(5, 12) }),
  i32('Requirements', 28, 'job3', 'Third class', { enum: jobs(13, 20) }),
  i32('Requirements', 32, 'job4', 'Fourth class', { enum: jobs(21, 28) }),
  i32('Requirements', 92, 'requiredStats', 'Stats', { array: 5, names: ['Str', 'Dex', 'Int', 'Vit', 'Luk'], help: 'Probably required stats. The US client doesn\'t check or show them' }),
  { name: 'minLevel', label: 'From level', off: 925, type: 'u8', group: 'Requirements', help: 'Levels shown for quest scrolls and random boxes' },
  { name: 'maxLevel', label: 'To level', off: 926, type: 'u8', group: 'Requirements', help: '200 and above is shown as ???' },

  i32('Wearing', 36, 'slot', 'Slot', { enum: SLOTS }),
  i32('Wearing', 40, 'slot2', 'Also covers the slot', { enum: { 0: 'None', 5: 'Pants', 15: 'Shield' }, help: 'Two-handed weapons and one-piece clothes' }),
  i32('Wearing', 44, 'cover', 'Hides', { enum: { 0: 'Nothing', 1: 'Cover 1', 2: 'Cover 2', 3: 'Cover 3', 4: 'Cover 4', 5: 'Cover 5', 6: 'Cover 6', 7: 'Whole head', 8: 'Whole body' }, help: 'Which parts of hair and body are not drawn [005B3E00]' }),
  i32('Wearing', 376, 'textures', 'Has textures', { array: 3, first: 1, help: '1 if the layer has a picture and an animation. The client has room for 6500 of them, all items together' }),
  { name: 'attackSpeed', label: 'Attack speed %', off: 880, type: 'u8', group: 'Wearing', help: '0 is the same as 100' },
  i32('Wearing', 300, 'balloon', 'Speech balloon', { help: 'Look of the chat balloon' }),
  { name: 'linkedItem', label: 'Changed with', off: 930, type: 'u16', ref: 'item', group: 'Wearing', help: 'Hair and pets: the item that changes them. Not 0 allows the change' },

  i32('Attack', 308, 'minAttack', 'Physical attack, from'),
  i32('Attack', 312, 'maxAttack', 'Physical attack, to'),
  i32('Attack', 316, 'physicalDamage', 'Physical damage'),
  i32('Attack', 292, 'magicAttack', 'Magic attack'),
  i32('Attack', 296, 'critical', 'Critical'),
  i32('Attack', 284, 'hitRate', 'Hit rate'),
  i32('Attack', 288, 'hitChance', 'Chance to hit'),
  four('Attack', 140, 'minElementDamage', 'Element damage, from'),
  four('Attack', 156, 'maxElementDamage', 'Element damage, to'),
  four('Attack', 172, 'bonusElementDamage', 'Element damage, added'),
  i32('Attack', 12, 'element', 'Element of a bomb', { enum: ELEMENTS }),

  i32('Stats and defense', 116, 'stats', 'Stats', { array: 6, names: ['Str', 'Dex', 'Int', 'Vit', 'Luk', 'Wis'] }),
  i32('Stats and defense', 224, 'defense', 'Defense'),
  i32('Stats and defense', 280, 'evasion', 'Evasion'),
  four('Stats and defense', 188, 'resistance', 'Resistance'),
  i32('Stats and defense', 264, 'maxHp', 'Max HP'),
  i32('Stats and defense', 268, 'maxMp', 'Max MP'),
  i32('Stats and defense', 204, 'oldHp', 'Max HP (old field)', { help: 'A few items only have this one, the tooltip doesn\'t show it' }),
  i32('Stats and defense', 208, 'oldMp', 'Max MP (old field)'),
  { name: 'walkSpeed', label: 'Moving speed', off: 216, type: 'f32', group: 'Stats and defense' },
  { name: 'jumpSpeed', label: 'Jump', off: 220, type: 'f32', group: 'Stats and defense' },
  i32('Stats and defense', 816, 'setEffect', 'Set effect', { ref: 'item', help: 'Item of the type Set effect. Its stats are added when all parts are worn' }),

  i32('Using it', 228, 'skill', 'Skill applied', { ref: 'skill' }),
  i32('Using it', 240, 'hp', 'HP recovered'),
  i32('Using it', 244, 'hpPercent', 'HP recovered %'),
  i32('Using it', 248, 'mp', 'MP recovered'),
  i32('Using it', 252, 'mpPercent', 'MP recovered %'),
  i32('Using it', 212, 'petFood', 'Food for a pet'),
  i32('Using it', 776, 'successBonus', 'Success chance added', { help: '10, 20 and 30 for the items that raise the chance of a recipe' }),
  flag('Using it', 16, 'fuel', 'Refuels'),
  i32('Using it', 860, 'pet', 'Pet', { ref: 'pet', covers: [[860, 4]], help: 'The pet that comes out of it',
    get: r => Math.max(0, r.readInt32LE(860)), set(rec, v) { v = +v; if (v > 0) rec.writeInt32LE(v, 860); else if (rec.readInt32LE(860) >= 0) rec.writeInt32LE(-10000, 860); } }),
  { name: 'quest', label: 'Quest', off: 928, type: 'u16', ref: 'quest', group: 'Using it', help: 'Started by a quest scroll' },
  i32('Using it', 692, 'enchantGrade', 'Grade of an enchant stone', { enum: ['Low', 'Middle', 'Advanced'] }),
  { name: 'boxItems', label: 'Contents of a random box', type: 'list', max: 5, group: 'Using it',
    columns: [{ name: 'item', label: 'Item', off: 894, type: 'u16', ref: 'item' }, { name: 'chance', label: 'Chance %', off: 904, type: 'f32' }] },
  { name: 'setMembers', label: 'Parts of the set or package', type: 'list', max: 5, group: 'Using it', columns: [{ name: 'item', label: 'Item', off: 796, type: 'i32', ref: 'item' }] },

  i32('Recipe', 360, 'result', 'Makes', { ref: 'item' }),
  i32('Recipe', 352, 'resultCount', 'Amount made'),
  { name: 'successChance', label: 'Chance of success %', off: 368, type: 'f32', group: 'Recipe' },
  { name: 'materials', label: 'Materials', type: 'list', max: 4, group: 'Recipe',
    columns: [{ name: 'item', label: 'Item', off: 320, type: 'i32', ref: 'item' }, { name: 'count', label: 'Amount', off: 336, type: 'i32', default: 1 }] },
  i32('Recipe', 780, 'recipeCost', 'Zed to make it'),
  i32('Recipe', 784, 'mixer', 'Mixer', { enum: ['None', 'Weapon', 'Armor', 'Supplies', 'Alchemy'] }),
  i32('Recipe', 788, 'cookBook', 'Cook book', { help: '1 to 3, which cook book has the recipe' }),
  i32('Recipe', 848, 'teacher', 'Belongs to the NPC', { ref: 'npc', covers: [[848, 4]], help: 'NPC the recipe is listed at. 999 in the file means none',
    get: r => { const v = r.readInt32LE(848); return v === 999 ? 0 : v; }, set(rec, v) { v = +v; if (v !== 0 || rec.readInt32LE(848) !== 999) rec.writeInt32LE(v, 848); } }),
  { name: 'bookRecipes', label: 'Recipes in the book', type: 'list', max: 20, group: 'Recipe', columns: [{ name: 'item', label: 'Recipe', off: 696, type: 'i32', ref: 'item' }] },
  i32('Recipe', 820, 'craftClass', 'Can be mixed', { enum: { 0: 'No', 1: 'Class 1', 2: 'Class 2', 3: 'Class 3', 4: 'Class 4' }, help: 'Not 0: the item can come out of a mixer. The difference between 1 and 4 is unknown' }),
  i32('Recipe', 864, 'gachaStone', 'Comes from the gacha stone', { ref: 'item', help: 'The client lists the item at this stone: 5099 or 5210 to 5214' }),

  i32('Icon', 404, 'sheet', 'Sheet', { help: 'Number of picdata/itempic_N.dat' }),
  i32('Icon', 388, 'iconX', 'Left'), i32('Icon', 392, 'iconY', 'Top'), i32('Icon', 396, 'iconW', 'Width'), i32('Icon', 400, 'iconH', 'Height'),
];

export const MAX_ITEM_ID = 6499;
export default guardIds(recordFile({
  id: 'items', title: 'Items', category: 'Game data', match: 'value/baseitemdata.dat', version: 4, size: 932, max: MAX_ITEM_ID,
  key: 'id', label: 'name', names: { type: 'item' }, columns: ['kind', 'type', 'level', 'job1', 'price'],
  help: 'The client has room for ids 1 to 6499. New equipment also needs its picture and animation.',
  fields: fillGaps(932, fields),
  // what almost every record has
  blank(rec) {
    rec.write('New item', 408, 'latin1');
    rec.writeInt32LE(5, 4); rec.writeInt32LE(108, 8); rec.writeInt32LE(100, 64);
    rec.writeInt32LE(32, 396); rec.writeInt32LE(32, 400); rec.writeInt32LE(1, 404); rec.writeInt32LE(-10000, 860);
  },
}), { max: MAX_ITEM_ID, why: 'The game stops with an error if an id is used twice or above 6499.' });
