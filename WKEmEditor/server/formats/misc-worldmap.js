// The world map: which maps belong to an area, and where their buttons are on the picture of the area.
import { UserError } from '../binary.js';
import { splitRecords } from '../schema.js';

// The number of the area decides the town [00574DF0], the town the picture picdata/0_worldmappic_<picture>.dat [006363C0]
export const AREAS = [[197, 197], [222, 222], [303, 303], [323, 303], [39, 39], [37, 39], [385, 385], [54, 39], [57, 57]].map(([town, picture]) => ({ town, picture }));
const SLOTS = 100, AREA_COUNT = 20, BUTTONS = 500;

const areas = {
  id: 'worldmapareas', title: 'World map areas', category: 'Maps', match: 'value/WorldMap/WorldMapIndex.dat',
  tables: [{
    id: 'records', title: 'Areas', size: SLOTS * 4, fixed: true, key: (rec, i) => i,
    label: (rec, i, ctx) => AREAS[i] ? ctx.name('map', AREAS[i].town) : 'Not used',
    fields: [{
      name: 'maps', label: 'Maps', type: 'list', max: SLOTS, columns: [
        { name: 'map', label: 'Map', off: 0, type: 'u16', ref: 'map' },
        { name: 'number', label: 'Number', off: SLOTS * 2, type: 'u16', help: 'Finds the map of a mission target, unique within the area' },
      ],
    }],
  }],
  // two arrays [20][100] one after the other [005757B0]
  parse(buf, path) {
    if (buf.length !== AREA_COUNT * SLOTS * 4) throw new UserError(`${path} has ${buf.length} bytes, expected ${AREA_COUNT * SLOTS * 4}`);
    const ids = splitRecords(buf, 0, AREA_COUNT, SLOTS * 2), numbers = splitRecords(buf, AREA_COUNT * SLOTS * 2, AREA_COUNT, SLOTS * 2);
    return { tables: { records: ids.map((b, i) => Buffer.concat([b, numbers[i]])) } };
  },
  build(doc) {
    const r = doc.tables.records;
    // the client stops reading all areas at a larger id [005757B0]
    for (const rec of r) for (let i = 0; i < SLOTS; i++) if (rec.readUInt16LE(i * 2) > 1000) throw new UserError('The world map can only have maps with an id up to 1000');
    return Buffer.concat([...r.map(b => b.subarray(0, SLOTS * 2)), ...r.map(b => b.subarray(SLOTS * 2))]);
  },
};

const buttons = {
  id: 'worldmapbuttons', title: 'World map buttons', category: 'Maps', match: 'value/WorldMap/WorldMapBtn.dat',
  tables: [{
    id: 'records', title: 'Buttons', size: 6, fixed: true, key: (rec, i) => i, label: (rec, i, ctx) => ctx.name('map', i), columns: ['x', 'y'],
    fields: [
      { name: 'map', label: 'Map', off: 0, type: 'u16', readonly: true, ref: 'map' },
      { name: 'x', label: 'X', off: 2, type: 'u16' }, { name: 'y', label: 'Y', off: 4, type: 'u16' },
    ],
  }],
  // int16 id[500], x[500], y[500]. The client takes x and y by map id and never looks at the ids [00576EC0]
  parse(buf, path) {
    if (buf.length !== BUTTONS * 6) throw new UserError(`${path} has ${buf.length} bytes, expected ${BUTTONS * 6}`);
    return { tables: { records: Array.from({ length: BUTTONS }, (_, i) => Buffer.concat([0, 1, 2].map(k => buf.subarray((k * BUTTONS + i) * 2, (k * BUTTONS + i) * 2 + 2)))) } };
  },
  build(doc) { return Buffer.concat([0, 1, 2].flatMap(k => doc.tables.records.map(r => r.subarray(k * 2, k * 2 + 2)))); },
};

export default [areas, buttons];
