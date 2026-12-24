// Windows of the interface [0040FED0]. The client reads all numbers as int16:
//   0 int32 checksum, 4 window: source x, y, screen x, y, width, height, 16 amounts of the five sections, 26 sections
// The code of the client refers to elements by their position in the file, so their order has a meaning.
// Which texture an element is drawn from is in the code too, see tools/extract-ui-sheets.py.
import { UserError, seal } from '../binary.js';
import { splitRecords } from '../schema.js';

const n = (name, label, off, more) => ({ name, label, off, type: 'i16', ...more });
const rect = (off, keys = ['x', 'y', 'w', 'h'], group = 'Position', help) => [
  n(keys[0], 'X', off, { group, help }), n(keys[1], 'Y', off + 2, { group, help }), n(keys[2], 'Width', off + 4, { group, help }), n(keys[3], 'Height', off + 6, { group, help }),
];
const HIT = ['hitX', 'hitY', 'hitW', 'hitH'], hitHelp = 'Where the mouse reacts. 0 = same as the picture';
const STACK = { 0: 'Side by side', 1: 'Below each other' };
const stateHelp = 'Where the pictures of the normal, hover and pressed state are';

// [0042CEE0, 0042B5E0]
const button = [
  n('srcX', 'X', 0, { group: 'Picture on the sheet' }), n('srcY', 'Y', 2, { group: 'Picture on the sheet' }),
  n('stacked', 'States are', 4, { group: 'Picture on the sheet', enum: STACK, help: stateHelp }),
  ...rect(6), ...rect(14, HIT, 'Clickable area', hitHelp),
];
// [0042E100, 0042E220]
const text = first => [
  first,
  n('effect', 'Effect', 2, { group: 'Text', enum: ['None', 'Outline (second colour)', 'Outline', 'Outline and shadow', 'Bold'] }),
  { name: 'color', label: 'Colour', off: 4, type: 'i16', array: 3, names: ['Red', 'Green', 'Blue'], group: 'Text' },
  { name: 'outline', label: 'Outline colour', off: 10, type: 'i16', array: 3, names: ['Red', 'Green', 'Blue'], group: 'Text' },
  { name: 'outline2', label: 'Second outline colour', off: 16, type: 'i16', array: 3, names: ['Red', 'Green', 'Blue'], group: 'Text' },
  ...rect(22),
];
const label = text(n('align', 'Alignment', 0, { group: 'Text', enum: ['Left', 'Centre', 'Right'] }));
const input = text(n('maxLength', 'Most characters', 0, { group: 'Text' }));
// the windows of the world map have a button for every map after the background, the text before it says for which one
const mapLabel = text(n('map', 'Map of the button', 0, { group: 'Text', ref: 'map' }));
const isWorldMap = ctx => /\/\d_PopupWorldMap_\d+\.dat$/i.test(ctx?.doc?.path ?? '');
const mapOf = (i, ctx) => { const r = isWorldMap(ctx) && ctx.doc.tables.labels[i]; return r ? ctx.name('map', r.readInt16LE(0)) : ''; };
const GROUP_HEAD = 4, BUTTON = 22, MAX_TABS = 30, GROUP = GROUP_HEAD + BUTTON * MAX_TABS;

const PATHS = [
  /^value\/(AttractivePoint|CashItemRecall|ItemTip|MonsterBook|NickNameChange|PlayerInfo|PopupEvent(\/[^/]+)?|PopupPVP|SexChange|SkillToolTip|SkillUI)\/[^/]+\.dat$/i,
  /^value\/(WorldMap\/)?\d_[^/]+\.dat$/i,
  /^value\/(PopConfirmation\d*|PopupCharm\w+|PopupWhiteDayEvent|TrustStore\w+|PartySetting|SearchItemUI|CPetToolTip|popup_\d_value)\.dat$/i,
];
/** False for buttons which only react to the mouse: without a place on the sheet, or as large as the window they are in */
export const hasPicture = (b, w) => (b.srcX !== 0 || b.srcY !== 0) && b.w > 0 && b.h > 0 && !(b.x === 0 && b.y === 0 && b.w >= w.w * 0.95 && b.h >= w.h * 0.9 && w.w > 60 && w.h > 60);
const numbered = title => (rec, i) => `${title} ${i}`;
export const SECTIONS = [
  { id: 'buttons', size: BUTTON, max: 100 }, { id: 'groups', size: GROUP, max: 30 }, { id: 'checks', size: 30, max: 15 },
  { id: 'labels', size: 30, max: 100 }, { id: 'inputs', size: 30, max: 15 },
];

export default {
  id: 'layouts', title: 'Window layout', category: 'Interface', match: PATHS,
  tables: [
    { id: 'window', title: 'Window', single: true, size: 12, label: () => 'Window', columns: ['x', 'y', 'w', 'h'], fields: [
      n('srcX', 'X', 0, { group: 'Picture on the sheet' }), n('srcY', 'Y', 2, { group: 'Picture on the sheet' }),
      n('x', 'X', 4, { group: 'Position', help: 'Many windows ignore this and open in the middle of the screen' }), n('y', 'Y', 6, { group: 'Position' }),
      n('w', 'Width', 8, { group: 'Position' }), n('h', 'Height', 10, { group: 'Position' }),
    ] },
    { id: 'buttons', title: 'Buttons', size: BUTTON, max: 100, label: (rec, i, ctx) => mapOf(i - 1, ctx) || `Button ${i}`, fields: button, columns: ['srcX', 'srcY', 'x', 'y', 'w', 'h'],
      help: 'The game finds a button by its number. Deleting one changes the numbers of all buttons after it.' },
    // [0042B700, 0042BCF0], only one of them is selected. Kept with room for all tabs, build() drops the unused ones
    { id: 'groups', title: 'Tab groups', size: GROUP, max: 30, label: numbered('Tab group'), columns: ['selected'], fields: [
      n('selected', 'Selected at first', 2, { help: 'Number of the tab, from 0. The selected one uses the pressed picture' }),
      { name: 'tabs', label: 'Tabs', type: 'list', max: MAX_TABS, count: { off: 0, type: 'i16' }, columns: button.map(({ group, ...f }) => ({
        ...f, off: f.off + GROUP_HEAD, stride: BUTTON, label: group === 'Clickable area' ? `Click ${f.label.toLowerCase()}` : f.name.startsWith('src') ? `Sheet ${f.label.toLowerCase()}` : f.label })) },
    ] },
    // [0042C140, 0042C5E0]
    { id: 'checks', title: 'Checkboxes', size: 30, max: 15, label: numbered('Checkbox'), columns: ['x', 'y', 'w', 'h'], fields: [
      n('checked', 'At first', 0, { group: 'Picture on the sheet', enum: ['Off', 'On'] }),
      n('srcX', 'Off: x', 2, { group: 'Picture on the sheet' }), n('srcY', 'Off: y', 4, { group: 'Picture on the sheet' }),
      n('srcX2', 'On: x', 8, { group: 'Picture on the sheet' }), n('srcY2', 'On: y', 10, { group: 'Picture on the sheet' }),
      n('stacked', 'Off: states are', 6, { group: 'Picture on the sheet', enum: STACK, help: stateHelp }),
      n('stacked2', 'On: states are', 12, { group: 'Picture on the sheet', enum: STACK, help: stateHelp }),
      ...rect(14), ...rect(22, HIT, 'Clickable area', hitHelp),
    ] },
    { id: 'labels', title: 'Texts', size: 30, max: 100, label: (rec, i, ctx) => mapOf(i, ctx) || `Text ${i}`, fields: (rec, ctx) => isWorldMap(ctx) ? mapLabel : label, columns: [ 'x', 'y', 'w', 'h'] },
    { id: 'inputs', title: 'Text inputs', size: 30, max: 15, label: numbered('Text input'), fields: input, columns: ['maxLength', 'x', 'y', 'w', 'h'] }, // [0042F750]
  ],
  parse(buf, path) {
    if (buf.length < 26) throw new UserError(`${path} is too short for a window layout`);
    const tables = { window: [buf.subarray(4, 16)] };
    let o = 26;
    SECTIONS.forEach(({ id, size, max }, i) => {
      const count = buf.readInt16LE(16 + i * 2);
      if (count < 0 || count > max) throw new UserError(`${path} has ${count} ${id}, the game allows ${max}`);
      if (id !== 'groups') { tables[id] = splitRecords(buf, o, count, size); o += count * size; return; }
      tables.groups = [];
      for (let g = 0; g < count; g++) {
        const tabs = o + 4 <= buf.length ? buf.readInt16LE(o) : -1, end = o + GROUP_HEAD + tabs * BUTTON;
        if (tabs < 0 || tabs > MAX_TABS || end > buf.length) throw new UserError(`${path} has a tab group which goes beyond the end of the file`);
        const rec = Buffer.alloc(GROUP);
        buf.copy(rec, 0, o, end);
        tables.groups.push(rec);
        o = end;
      }
    });
    if (o !== buf.length) throw new UserError(`${path} has ${buf.length} bytes, expected ${o} for its elements`);
    return { tables };
  },
  build({ tables }) {
    const head = Buffer.alloc(26);
    tables.window[0].copy(head, 4);
    SECTIONS.forEach(({ id }, i) => head.writeInt16LE(tables[id].length, 16 + i * 2));
    return seal(Buffer.concat([head, ...SECTIONS.flatMap(({ id }) => id === 'groups'
      ? tables.groups.map(r => r.subarray(0, GROUP_HEAD + r.readInt16LE(0) * BUTTON)) : tables[id])]));
  },
};
