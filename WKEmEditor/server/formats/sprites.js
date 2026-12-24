// Animation data. One record has 40 actions with 10 frames each, as parallel arrays [00410CB0, 00411060, 00411650].
//
// 17768 bytes, int32: kind, id, then [40][10] of x, y (centre of the frame relative to the object), half width, half height,
// left, top, width, height (in the picture), facing, delay, then frames per action [40], then [40][10] picture numbers.
// The client draws the frame at x - width / 2, y - height / 2 [0048F370]. It finds a frame with action * 10 + frame, so an action
// with more than 10 frames continues in the cells of the next ones, which have to be unused then.
//
// 6448 bytes, int16: kind, item id, ?, equipment type, 40 unused bytes, then x, y, left, top, width, height, facing, picture
// from 48 on [0045E590].
// The client sets the direction of all frames with a picture to 1 [0048ADE0], so the one in the file has no effect.
// Worn equipment has neither frame counts nor delays, it follows the character's.
import { UserError, seal, xorCopy } from '../binary.js';
import { splitRecords } from '../schema.js';

const COMMON = { 1: 'Walk', 4: 'Stand', 6: 'Jump', 18: 'Hit', 19: 'Die', 23: 'Attack 1', 24: 'Attack 2', 25: 'Attack 3', 31: 'Idle' };
const CHARACTER = {
  1: 'Walk', 2: 'Walk, armed', 3: 'Brace', 4: 'Stand, ready', 5: 'Stand, armed', 6: 'Jump', 7: 'Jump, armed', 8: 'Air attack 1', 9: 'Air attack 2', 10: 'Air attack 3', 11: 'Air attack 4',
  12: 'Crouch', 13: 'Crouch, armed', 14: 'Crouch attack 1', 15: 'Crouch attack 2', 16: 'Crouch attack 3', 17: 'Crouch attack 4', 18: 'Hit', 19: 'Knocked down', 20: 'Crawl', 21: 'Hold out', 22: 'Guard',
  23: 'Attack 1', 24: 'Attack 2', 25: 'Attack 3', 26: 'Attack 4', 27: 'Attack 5', 28: 'Attack 6', 29: 'Attack 7', 30: 'Attack 8', 31: 'Idle', 32: 'Sit', 33: 'Shoot', 34: 'Crouch and shoot', 35: 'Jump and shoot',
};
/** Named after what the pictures show. Worn equipment follows the character */
export const actionName = (a, type) => (type === 'character' || type === 'wear' ? CHARACTER : COMMON)[a] ?? `Action ${a}`;

const N = 40, F = 10, CELLS = N * F;
export const NPC_SIZE = 17768, WEAR_SIZE = 6448;
const HEAD = 8, AX = 1600;
/** Offsets of the arrays in a full record */
export const FULL = { ox: HEAD, oy: HEAD + AX, halfW: HEAD + 2 * AX, halfH: HEAD + 3 * AX, x: HEAD + 4 * AX, y: HEAD + 5 * AX, w: HEAD + 6 * AX, h: HEAD + 7 * AX,
  facing: HEAD + 8 * AX, delay: HEAD + 9 * AX, counts: HEAD + 10 * AX, pic: HEAD + 10 * AX + 4 * N };
/** Offsets in a worn equipment record; size is that of one number, 2 or 4 */
export const wearLayout = size => Object.fromEntries(['ox', 'oy', 'x', 'y', 'w', 'h', 'facing', 'pic'].map((k, i) => [k, 24 * size + i * CELLS * size]));

const LABELS = { ox: 'Centre X', oy: 'Centre Y', halfW: 'Half width', halfH: 'Half height', x: 'Left', y: 'Top', w: 'Width', h: 'Height', facing: 'Direction', delay: 'Delay (ticks)', pic: 'Picture' };
const columns = (layout, action, type) => Object.keys(LABELS).filter(k => layout[k] !== undefined)
  .map(name => ({ name, label: LABELS[name], off: layout[name] + action * F * (type === 'i16' ? 2 : 4), type }));

/** How many frames an action can have: up to the next used action, because its cells may continue there */
export function room(rec, action, counts = FULL.counts) {
  const n = rec.readInt32LE(counts + action * 4);
  let next = action + 1;
  while (next < N && rec.readInt32LE(counts + next * 4) === 0) next++;
  return Math.max(n, (next - action) * F);
}
const raw = size => ({ name: 'raw', label: 'Whole record', off: 0, type: 'hex', len: size, hidden: true });
const KINDS = { 0: 'Unused', 2: 'Character, pet or item', 3: 'Equipment', 6: 'NPC or monster' };

const fullFields = (idRef, type) => rec => [
  { name: 'kind', label: 'Kind', off: 0, type: 'i32', enum: KINDS },
  { name: 'id', label: 'Id', off: 4, type: 'i32', ...(idRef && { ref: idRef }) },
  ...Array.from({ length: N }, (_, a) => ({
    name: `action${a}`, label: `${actionName(a, type)} (${a})`, type: 'list', max: room(rec, a), count: { off: FULL.counts + a * 4, type: 'i32' },
    columns: columns(FULL, a, 'i32'), hidden: rec.readInt32LE(FULL.counts + a * 4) === 0,
  })),
  raw(NPC_SIZE),
];
const wearFields = size => {
  const type = size === 2 ? 'i16' : 'i32', layout = wearLayout(size), total = 24 * size + 8 * CELLS * size;
  const list = [
    { name: 'kind', label: 'Kind', off: 0, type, enum: KINDS },
    { name: 'item', label: 'Item', off: size, type, ref: 'item' },
    { name: 'unk2', label: 'Unknown 2', off: 2 * size, type, hidden: true },
    { name: 'equipType', label: 'Equipment type', off: 3 * size, type },
  ];
  return rec => [...list, ...Array.from({ length: N }, (_, a) => {
    const cols = columns(layout, a, type), used = cols.some(c => { for (let i = 0; i < F * size; i++) if (rec[c.off + i]) return true; return false; });
    return { name: `action${a}`, label: `${actionName(a, 'wear')} (${a})`, type: 'list', max: F, columns: cols, hidden: !used };
  }), { name: `unk${4 * size}`, label: 'Unused', off: 4 * size, type: 'hex', len: 20 * size, hidden: true }, raw(total)];
};
// 30 instead of 40 actions. The client doesn't load these three kinds of files any more
const OLD_SIZE = 13328, oldAt = i => 8 + i * 1200;
const oldFields = () => [
  { name: 'kind', label: 'Kind', off: 0, type: 'i32', enum: KINDS },
  { name: 'id', label: 'Id', off: 4, type: 'i32' },
  ...Array.from({ length: 30 }, (_, a) => ({
    name: `action${a}`, label: `Action ${a}`, type: 'list', max: F, count: { off: oldAt(10) + a * 4, type: 'i32' },
    columns: ['ox', 'oy', 'halfW', 'halfH', 'x', 'y', 'w', 'h', 'facing', 'delay'].map((name, i) => ({ name, label: LABELS[name], off: oldAt(i) + a * 40, type: 'i32' }))
      .concat({ name: 'pic', label: 'Picture', off: oldAt(10) + 120 + a * 40, type: 'i32' }),
  })),
  raw(OLD_SIZE),
];

/** All records of one size in a row, the number of a record is its id */
const sumFile = (id, title, match, size, count, fields, label, help) => ({
  id, title, category: 'Animations', match, help, noRefs: true,
  tables: [{ id: 'records', title, size, fixed: true, fields, columns: [], label }],
  parse(buf, path) {
    if (buf.length % size || buf.length > size * count) throw new UserError(`${path} has ${buf.length} bytes, expected up to ${count} records of ${size}`);
    return { tables: { records: splitRecords(buf, 0, buf.length / size, size) } };
  },
  build: doc => Buffer.concat(doc.tables.records),
});

/** One record behind a checksum. The size decides which kind it is */
const single = (id, title, match, idRef, help, encoded = false) => {
  const pick = rec => rec.length === NPC_SIZE ? full(rec) : rec.length === 2 * WEAR_SIZE ? wear4(rec) : oldFields(rec);
  const full = fullFields(idRef, idRef === 'item' || id === 'characterSprite' ? 'character' : 'npc'), wear4 = wearFields(4);
  return {
    id, title, category: 'Animations', match, help, noRefs: true,
    tables: [{ id: 'record', title, single: true, fields: pick, columns: [], key: rec => rec.readInt32LE(4), label: (rec, i, ctx) => (idRef && ctx.name(idRef, rec.readInt32LE(4))) || '' }],
    parse(buf, path) {
      const b = encoded ? xorCopy(buf) : buf;
      if (![NPC_SIZE, 2 * WEAR_SIZE, OLD_SIZE].includes(b.length - 4)) throw new UserError(`${path} has ${b.length} bytes, that isn't animation data`);
      return { tables: { record: [b.subarray(4)] } };
    },
    build(doc) {
      const out = seal(Buffer.concat([Buffer.alloc(4), doc.tables.record[0]]));
      return encoded ? xorCopy(out) : out;
    },
  };
};

export default [
  sumFile('npcSprites', 'NPC animations', ['value/npcdataSum.dat'], NPC_SIZE, 1000, fullFields(), (r, i, ctx) => ctx.name('npc', i)),
  sumFile('wearSprites', 'Equipment animations', ['value/wearitemdataSum.dat'], WEAR_SIZE, 6500, wearFields(2), (r, i, ctx) => ctx.name('item', r.readUInt16LE(2)),
    'The order follows the items and is kept up to date by the editor.'),
  sumFile('npcSpritesOld', 'NPC animations (old copy)', 'value/value/npcdataSum.dat', NPC_SIZE, 1000, fullFields(), (r, i, ctx) => ctx.name('npc', i), 'The game doesn\'t read this copy.'),
  sumFile('wearSpritesOld', 'Equipment animations (old copy)', 'value/value/wearitemdataSum.dat', WEAR_SIZE, 6500, wearFields(2), (r, i, ctx) => ctx.name('item', r.readUInt16LE(2)), 'The game doesn\'t read this copy.'),
  single('petSprite', 'Pet animation', /^value\/petdata_\d+\.dat$/i, 'pet'),
  single('characterSprite', 'Character animation', /^value\/(character|pat)data_\d+\.dat$/i, null),
  single('itemSprite', 'Vehicle and shop timing', /^value\/(T|shop)_\d+\.dat$/i, 'item', 'The game takes only the number of frames and the delays from these files.'),
  single('eyeSprite', 'Animated equipment', /^value\/eyeframedata[ABC]?_\d+\.dat$/i, 'item', 'Equipment that has an animation of its own.'),
  single('earSprite', 'Ear animation', /^value\/wearitemdataear_\d+\.dat$/i, null),
  single('npcSpriteLoose', 'NPC animation (single file)', /^value\/npcdata_\d+\.dat$/i, 'npc', 'The game reads npcdataSum.dat instead.'),
  single('npcSpriteStray', 'NPC animation (left over in picdata)', /^picdata\/npcdata_\d+\.dat$/i, 'npc', 'The game doesn\'t read these files.', true),
];
