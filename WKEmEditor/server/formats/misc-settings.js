// Small files: animations of balloons and cash effects, settings, and files the client no longer reads.
import { UserError, seal } from '../binary.js';
import { recordFile, splitRecords } from '../schema.js';

/** Records without a header, the amount follows from the size */
const bare = ({ size, count, ...o }) => {
  const { id, title, category, match, help, ...table } = o;
  return {
    id, title, category, match, help, tables: [{ id: 'records', title, size, ...table }],
    parse(buf, path) {
      if (buf.length % size || count && buf.length !== count * size) throw new UserError(`${path} has ${buf.length} bytes, expected ${count ? count * size : `a multiple of ${size}`}`);
      return { tables: { records: splitRecords(buf, 0, buf.length / size, size) } };
    },
    build: doc => Buffer.concat(doc.tables.records),
  };
};

// [004010F0, 00401270, 004014E0]
const part = (n, name, label, help) => ({
  name, label, help, type: 'list', max: 20, count: { off: 956 + n * 2, type: 'i16' },
  columns: [['picture', 'Picture', 962], ['x', 'X', 116], ['y', 'Y', 236], ['sourceX', 'Source X', 356], ['sourceY', 'Source Y', 476], ['width', 'Width', 596], ['height', 'Height', 716], ['delay', 'Frames shown', 836]]
    .map(([name, label, off]) => ({ name, label, off: off + n * 40, type: 'i16' })),
});
const animations = bare({
  id: 'effectanimations', title: 'Balloon and effect animations', category: 'Animations', match: 'value/AniData.dat', size: 1082, max: 1000,
  key: 'id', label: 'name', columns: ['next', 'additive'], help: 'Pictures are numbers in the list of effect pictures (Home_Ani_Image_List.dat).',
  create: () => { const b = Buffer.alloc(1082); b.fill(0xCC, 5, 36); return b; },
  fields: [
    { name: 'id', label: 'Id', off: 0, type: 'i32', help: 'Below 1000' },
    { name: 'name', label: 'Name', off: 4, type: 'str', len: 32, enc: 'cp949', help: 'Only for people, the game doesn\'t show it' },
    { name: 'additive', label: 'Glow', off: 36, type: 'i32', flag: true, help: 'Adds the colours to what is behind' },
    { name: 'transparency', label: 'Transparency', off: 40, type: 'i32', help: '0 is solid, 255 invisible' },
    { name: 'next', label: 'Next animation', off: 44, type: 'i32', help: 'Plays after this one. 0: repeats itself' },
    { name: 'layer', label: 'Layer', off: 48, type: 'i32', help: 'Drawn together with the other animations of this layer, 0 or 1' },
    { name: 'unk52', off: 52, type: 'hex', len: 64, hidden: true },
    part(0, 'top', 'Frames'), part(1, 'middle', 'Middle frames', 'Balloons: repeated for every line of text'), part(2, 'bottom', 'Bottom frames', 'Balloons: below the text'),
  ],
});

const effectPictures = bare({
  id: 'effectpictures', title: 'Effect pictures', category: 'Animations', match: 'value/Home_Ani_Image_List.dat', size: 272, count: 500, fixed: true,
  label: 'file', columns: ['width', 'height'], help: 'The game reads only the first 100.',
  fields: [
    { name: 'file', label: 'File', off: 16, type: 'str', len: 256, help: 'For example picdata\\homeani_1.dat' },
    { name: 'width', label: 'Width', off: 0, type: 'i32' }, { name: 'height', label: 'Height', off: 4, type: 'i32' },
    { name: 'format', label: 'Pixel format', off: 8, type: 'i32', enum: { 0: 'None', 21: 'A8R8G8B8', 25: 'A1R5G5B5', 26: 'A4R4G4B4', 827611204: 'DXT1', 894720068: 'DXT5' } },
    { name: 'pool', label: 'Memory pool', off: 12, type: 'i32' },
  ],
});

// [0040FE20]
const system = {
  id: 'system', title: 'Start settings', category: 'Technical', match: 'value/sysvalue.dat', noRefs: true,
  tables: [{
    id: 'records', title: 'Settings', single: true, size: 6,
    fields: [
      { name: 'scene', label: 'First screen', off: 0, type: 'i8', enum: { 1: 'Test screen', 2: 'Game', 3: 'Login' }, help: 'The game needs Login' },
      { name: 'offline', label: 'Without a server', off: 1, type: 'i8', flag: true, help: 'Leftover for tests of the developers' },
      { name: 'startMap', label: 'Start map without a server', off: 2, type: 'i8' },
      { name: 'unk8', off: 3, type: 'i8', hidden: true }, { name: 'unk9', off: 4, type: 'i8', hidden: true }, { name: 'unk10', off: 5, type: 'i8', hidden: true },
    ],
  }],
  parse(buf, path) {
    if (buf.length !== 11) throw new UserError(`${path} has ${buf.length} bytes, expected 11`);
    return { tables: { records: [buf.subarray(5)] }, head: buf.subarray(0, 5) };
  },
  build: doc => seal(Buffer.concat([doc.head, doc.tables.records[0]])),
};

const KEYS = { 0: 'None', 8: 'Backspace', 9: 'Tab', 13: 'Enter', 16: 'Shift', 17: 'Ctrl', 18: 'Alt', 27: 'Esc', 32: 'Space', 33: 'Page Up', 34: 'Page Down', 35: 'End', 36: 'Home', 37: 'Left', 38: 'Up', 39: 'Right', 40: 'Down', 45: 'Insert', 46: 'Delete',
  160: 'Left Shift', 161: 'Right Shift', 162: 'Left Ctrl', 163: 'Right Ctrl', 164: 'Left Alt', 165: 'Right Alt', 186: ';', 187: '=', 188: ',', 189: '-', 190: '.', 191: '/', 192: '`', 219: '[', 220: '\\', 221: ']', 222: '\'' };
for (let i = 48; i <= 57; i++) KEYS[i] = String(i - 48);
for (let i = 65; i <= 90; i++) KEYS[i] = String.fromCharCode(i);
for (let i = 1; i <= 12; i++) KEYS[111 + i] = `F${i}`;
const number = (rec, i) => `Action ${i + 1}`;

export default [
  animations, effectPictures, system,
  bare({ // [005D7880]
    id: 'keys', title: 'Saved keys', category: 'Technical', match: 'value/KeySaveData.dat', size: 4, fixed: true, label: number, columns: ['key'],
    help: 'The game writes this file when the keys are changed in its options. Nothing in it seems to read the file again.',
    fields: [{ name: 'key', label: 'Key', off: 0, type: 'i32', enum: KEYS }],
  }),
  bare({ // [00527FB0]
    id: 'gamepad', title: 'Saved gamepad buttons', category: 'Technical', match: 'value/JoySaveData.dat', size: 4, count: 29, fixed: true, label: number, columns: ['button'],
    help: 'The game writes this file when the gamepad is changed in its options.',
    fields: [{ name: 'button', label: 'Button', off: 0, type: 'i32', enum: { 100: 'Keyboard only', ...Object.fromEntries(Array.from({ length: 16 }, (_, i) => [i, `Button ${i + 1}`])) } }],
  }),
  recordFile({
    id: 'oldmonsters', title: 'Old monster areas', category: 'Unused files', match: /^value\/monsterdata_\d+\.dat$/i, header: 2, countOff: 0, countType: 'u16', checksum: false, size: 24, noRefs: true,
    help: 'The game doesn\'t read this file. Its monsters are in the MopRejenData files.', columns: ['x', 'y', 'width', 'height', 'unk16', 'unk20'],
    fields: ['x', 'y', 'width', 'height', 'unk16', 'unk20'].map((name, i) => ({ name, label: ['X', 'Y', 'Width', 'Height', 'Unknown 1', 'Unknown 2'][i], off: i * 4, type: 'i32' })),
  }),
];
