// Start values of classes, pets, what pets say and the short texts of skills.
import { recordFile, splitRecords } from '../schema.js';
import { UserError } from '../binary.js';
import { fillGaps, guardIds } from '../gaps.js';
import { JOBS } from './items.js';

const i32 = (group, off, name, label, more) => ({ name, label, off, type: 'i32', group, ...more });
const STATS = ['Str', 'Dex', 'Int', 'Vit', 'Luk', 'Wis'];
/** Both files have the same layout */
const common = enc => [
  i32('General', 0, 'id', 'Id'),
  { name: 'name', label: 'Name', off: 132, type: 'str', len: 20, enc, group: 'General' },
  { name: 'description', label: 'Description', off: 152, type: 'str', len: 256, enc, group: 'General' },
  i32('Values', 16, 'stats', 'Stats', { array: 6, names: STATS }),
  { name: 'walkSpeed', label: 'Moving speed', off: 56, type: 'f32', group: 'Values' },
  { name: 'jumpSpeed', label: 'Jump', off: 60, type: 'f32', group: 'Values' },
];

// [00411C40]: ids are an index below 29
const classes = guardIds(recordFile({
  id: 'classes', title: 'Classes', category: 'Game data', match: 'value/basecharacterstatdata.dat', version: 8, size: 428, max: 28,
  key: 'id', label: r => JOBS[r.readInt32LE(0)] ?? '', columns: ['name', 'walkSpeed', 'jumpSpeed'],
  help: 'Start values of new characters. Only classes 1 to 4 use them. The names are Korean because the US client shows its own.',
  fields: fillGaps(428, common('cp949')),
}), { max: 28, why: 'The client has room for 28 classes.' });

// [00411E30]: ids are an index below 35
const pets = guardIds(recordFile({
  id: 'pets', title: 'Pets', category: 'Game data', match: 'value/basepetstatdata.dat', version: 11, size: 428, max: 34,
  key: 'id', label: 'name', names: { type: 'pet' }, columns: ['maxMana', 'item'],
  help: 'The client has room for pets 1 to 34. A pet also needs its picture and animation, and an item that contains it.',
  fields: fillGaps(428, [
    ...common('cp949').map(f => f.name === 'description' ? { ...f, help: '!~ starts a new line' } : f),
    i32('Values', 48, 'maxMana', 'Most mana', { help: 'Shown in the pet window' }),
    { name: 'forms', label: 'Evolves into', off: 408, type: 'u16', array: 4, first: 2, ref: 'pet', group: 'Evolution and skills', help: 'The pet at stages 2 to 5' },
    { name: 'item', label: 'Item', off: 416, type: 'u16', ref: 'item', group: 'Evolution and skills', help: 'Stored with the pet, no use of it was found in the client' },
    { name: 'skills', label: 'Skills', off: 420, type: 'u16', array: 4, first: 1, ref: 'skill', group: 'Evolution and skills', help: 'Skill 95 picks up items' },
  ]),
  blank(rec) { rec.write('New pet', 132, 'latin1'); rec.writeInt32LE(100, 48); rec.writeInt32LE(1, 104); rec.writeInt32LE(140, 108); rec.writeInt32LE(240, 112); rec.writeUInt16LE(95, 420); },
}), { max: 34, why: 'The client has room for pets 1 to 34, each id once.' });

const WORDS = 7524, SITUATIONS = 40;
const phrase = (n, label) => ({ name: `phrase${n}`, label, off: 324 + (n - 1) * 90, stride: 180, type: 'str', len: 90, enc: 'cp949' });
const words = guardIds({
  id: 'petWords', title: 'Pet phrases', category: 'Game data', match: 'value/PetWord.dat',
  help: 'What pets say. Row 1 is situation 0.',
  tables: [{
    id: 'records', title: 'Pets', size: WORDS, max: 34, key: 'pet', label: (r, i, ctx) => ctx?.name?.('pet', r.readInt32LE(0)) ?? '',
    fields: [
      { name: 'pet', label: 'Pet', off: 0, type: 'i32', ref: 'pet' },
      { name: 'lines', label: 'Situations', type: 'list', max: SITUATIONS, columns: [{ name: 'chance', label: 'Chance %', off: 4, type: 'i32' }, phrase(1, 'Phrase 1'), phrase(2, 'Phrase 2')] },
      { name: 'counts', label: 'Phrases for each situation', off: 164, type: 'i32', array: SITUATIONS, readonly: true, hidden: true, help: 'Follows from the phrases' },
    ],
    // the client chooses one of the first `count` phrases, so an empty first one must not be counted
    normalize(rec) {
      const out = Buffer.from(rec);
      for (let s = 0; s < SITUATIONS; s++) {
        const a = 324 + s * 180, b = a + 90;
        if (!out[a] && out[b]) { out.copy(out, a, b, b + 90); out.fill(0, b, b + 90); }
        out.writeInt32LE(out[b] ? 2 : out[a] ? 1 : 0, 164 + s * 4);
        if (!out[a]) out.writeInt32LE(0, 4 + s * 4); // with a chance but no phrase the client divides by zero
      }
      return out;
    },
  }],
  parse(buf, path) {
    if (!buf.length || buf.length % WORDS) throw new UserError(`${path} has ${buf.length} bytes, must be a multiple of ${WORDS}`);
    return { tables: { records: splitRecords(buf, 0, buf.length / WORDS, WORDS) } };
  },
  build: doc => Buffer.concat(doc.tables.records),
}, { max: 34, why: 'The client has room for pets 1 to 34, each once.' });

const TEXTS = 1000, TEXT = 108;
const texts = {
  id: 'skillTexts', title: 'Skill captions', category: 'Game data', match: 'value/SkillAccount.dat',
  help: 'Name and text shown for active effects and pet skills. The place in the file is the id of the skill, so records can\'t be added or removed. Some texts are too long and run into the next record.',
  tables: [{
    id: 'records', title: 'Skill captions', size: TEXT, fixed: true, label: 'name', columns: ['text'],
    fields: [
      { name: 'id', label: 'Skill', off: 0, type: 'u16', help: 'Not used by the client' },
      { name: 'name', label: 'Name', off: 2, type: 'str', len: 25, enc: 'cp949' },
      { name: 'text', label: 'Text', off: 27, type: 'str', len: 81, enc: 'cp949' },
    ],
  }],
  parse(buf, path) {
    if (buf.length !== TEXTS * TEXT) throw new UserError(`${path} has ${buf.length} bytes, the client reads ${TEXTS * TEXT}`);
    return { tables: { records: splitRecords(buf, 0, TEXTS, TEXT) } };
  },
  build: doc => Buffer.concat(doc.tables.records),
};

export default [classes, pets, words, texts];
