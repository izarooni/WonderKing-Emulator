// Monster book [005B6490]. No checksum, the client reads the records as they are.
import { recordFile } from '../schema.js';

const picture = (n, group, ref, refLabel) => {
  const off = 684 + n * 84, name = `card${n + 1}`;
  return [
    { name: `${name}${ref === 'npc' ? 'Npc' : 'Item'}`, label: refLabel, off: off + 80, type: 'i32', ref, group },
    { name: `${name}File`, label: 'Picture file', off: off + 16, type: 'str', len: 64, group, help: 'A file in picdata/MonsterBook' },
    ...['X', 'Y', 'Width', 'Height'].map((label, i) => ({ name: `${name}${label}`, label, off: off + i * 4, type: 'i32', group })),
  ];
};

export default recordFile({
  id: 'monsterbook', title: 'Monster book', category: 'Game data', match: 'value/MonsterBook/CollectionClientData.ccb',
  header: 4, countOff: 0, checksum: false, size: 1020, key: 'npc', label: 'name', columns: ['page', 'position', 'cash'],
  fields: [
    { name: 'npc', label: 'Monster', off: 8, type: 'i32', ref: 'npc' },
    { name: 'name', label: 'Name', off: 24, type: 'str', len: 17 },
    { name: 'cash', label: 'Item Mall book', off: 12, type: 'i32', flag: true, help: 'In the second book, whose cards come from the Item Mall' },
    { name: 'page', label: 'Page', off: 4, type: 'i32', help: 'From 1. The amount of pages follows from the amount of monsters, 6 on each.' },
    { name: 'position', label: 'Position on the page', off: 0, type: 'i32', enum: ['Top left', 'Top middle', 'Top right', 'Bottom left', 'Bottom middle', 'Bottom right'] },
    { name: 'transformCost', label: 'Card sets for a transformation', off: 16, type: 'i32' },
    { name: 'minutes', label: 'Minutes of the transformation', off: 20, type: 'i32', help: 'Not used by the client. The time that counts is that of the skill.' },
    ...[1, 2, 3, 4, 5].map(i => ({ name: `line${i}`, label: `Line ${i}`, off: 41 + (i - 1) * 128, type: 'str', len: 128, group: 'Description' })),
    { name: 'unk681', off: 681, type: 'hex', len: 3, hidden: true },
    ...picture(0, 'Card 1', 'item', 'Item'), ...picture(1, 'Card 2', 'item', 'Item'), ...picture(2, 'Card 3', 'item', 'Item'),
    ...picture(3, 'Large picture', 'npc', 'Monster'),
  ],
});
