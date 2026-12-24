// Maps: names, ground and scenery (mapdata), monsters and portals (MopRejenData), intro texts (warp), minimaps.
//
// Addresses in brackets are functions of the client (Load.exe): mapdata is read in [00410480], MopRejenData in [004124F0],
// the collision areas are made in [0045D870].
import { recordFile, splitRecords } from '../schema.js';
import { UserError, seal } from '../binary.js';

const i32 = (off, name, label, rest) => ({ name, label, off, type: 'i32', ...rest });
const box = (off = 0, group = 'Position') => [i32(off, 'x', 'X', { group }), i32(off + 4, 'y', 'Y', { group }), i32(off + 8, 'w', 'Width', { group }), i32(off + 12, 'h', 'Height', { group })];
const buffer = (size, values) => { const b = Buffer.alloc(size); for (const [o, v] of Object.entries(values)) b.writeInt32LE(v, +o); return b; };

// ---- names
/** "0005_Elgaill Town" -> "Elgaill Town" */
export const plainName = s => s.replace(/^\d+_/, '').trim();
const KINDS = ['Normal', 'Special', 'Mission'];
const nameFields = enc => [
  i32(4, 'id', 'Id', { help: 'Below 1000' }),
  { name: 'name', label: 'Name', off: 8, type: 'str', len: 32, enc, help: 'Begins with the four digits of the id and _' },
  i32(0, 'kind', 'Kind', { enum: KINDS, help: 'The same value as in the map file' }),
];
const names = recordFile({
  id: 'mapNames', title: 'Map names', category: 'Maps', match: 'value/basemapdata.dat', version: 12, size: 40, max: 1000,
  key: 'id', label: rec => plainName(readName(rec)), names: { type: 'map' }, columns: ['kind'], fields: nameFields(),
});
const koreanNames = recordFile({
  id: 'mapNamesKorean', title: 'Korean map names', category: 'Maps', match: 'value/basemapstatdata.dat', version: 12, size: 40,
  help: 'Left over from the Korean version, the client doesn\'t read it.', key: 'id', label: 'name', columns: ['kind'], fields: nameFields('cp949'),
});
function readName(rec) { const end = rec.indexOf(0, 8); return rec.toString('latin1', 8, end < 0 ? 40 : end); }

// ---- mapdata_N.dat
const TYPES = { 0: 'Normal', 1: 'Town', 2: 'Open market', 5: 'Guild war', 6: 'Mini game', 7: 'Boss nest', 8: 'Mining site', 9: 'Bonus map', 10: 'Halloween', 11: 'Event or PvP', 13: 'Arena' };
const header = {
  id: 'map', title: 'Map', size: 40, single: true, // bytes 4 to 44 of the file; the counts behind them are written by build
  fields: [
    i32(16, 'width', 'Width'), i32(20, 'height', 'Height'),
    i32(4, 'id', 'Id', { readonly: true }),
    i32(8, 'kind', 'Kind', { enum: KINDS }),
    i32(12, 'type', 'Type', { enum: TYPES, help: 'Decides what is allowed, for example returning or using items. The names are taken from the maps which have the type' }),
    i32(36, 'town', 'Town', { ref: 'map', help: 'Where players return to, and the page of the world map' }),
    i32(32, 'worldMarker', 'World map marker', { group: 'World map' }),
    i32(24, 'worldNext1', 'Neighbouring marker 1', { group: 'World map' }), i32(28, 'worldNext2', 'Neighbouring marker 2', { group: 'World map' }),
    i32(0, 'version', 'Version', { hidden: true, readonly: true }),
  ],
};
const FORMAT = { enum: ['Hard edges (_1b)', 'Soft edges (_8b)'] };
const backgrounds = {
  id: 'backgrounds', title: 'Background layers', size: 292, max: 10, label: rec => `${rec.readInt32LE(0)} x ${rec.readInt32LE(4)}`,
  help: 'The first layer uses the pictures mappic_N_1b.dat, all others mappic_N_8b.dat. A layer smaller than the map scrolls more slowly.',
  create: () => buffer(292, { 0: 1024, 4: 768, 8: 1, 92: 512, 132: 512, 252: 1 }),
  fields: [
    i32(0, 'w', 'Width'), i32(4, 'h', 'Height'),
    { name: 'parts', label: 'Parts', type: 'list', max: 10, count: { off: 8, type: 'i32' }, columns: [
      { name: 'x', label: 'X', off: 12, type: 'i32' }, { name: 'y', label: 'Y', off: 52, type: 'i32' },
      { name: 'w', label: 'Width', off: 92, type: 'i32', default: 512 }, { name: 'h', label: 'Height', off: 132, type: 'i32', default: 512 },
      { name: 'srcX', label: 'Picture X', off: 172, type: 'i32' }, { name: 'srcY', label: 'Picture Y', off: 212, type: 'i32' },
      { name: 'picture', label: 'Picture', off: 252, type: 'i32', default: 1 }] },
  ],
};
const tileTable = (id, title, max, help) => ({
  id, title, size: 32, max, help, label: rec => `Picture ${rec.readInt32LE(28)}`, columns: ['x', 'y', 'w', 'h', 'picture', 'format'],
  create: rows => { const r = Buffer.alloc(32); if (rows.length) rows.at(-1).copy(r); else buffer(32, { 8: 64, 12: 64, 24: 1, 28: 1 }).copy(r); return r; },
  fields: [...box(), i32(28, 'picture', 'Picture', { group: 'Picture' }), i32(24, 'format', 'Kind of picture', { group: 'Picture', ...FORMAT }),
    i32(16, 'srcX', 'X in the picture', { group: 'Picture' }), i32(20, 'srcY', 'Y in the picture', { group: 'Picture' })],
});
export const ANIMATION_TYPES = { 0: 'Hard edges (_1b)', 1: 'Soft edges (_8b)', 2: 'Glow (_1b)', 4: 'Crossfade, glow (_1b)', 5: 'Crossfade (_8b)' };
const isFade = rec => [4, 5].includes(rec.readInt32LE(24));
const animationFields = rec => [
  ...box(4),
  i32(0, 'layer', 'Layer', { help: '0 to 9: fixed to this background layer and moves with it. 10: part of the map' }),
  i32(24, 'type', 'Type', { enum: ANIMATION_TYPES }),
  { name: 'frames', label: 'Frames', type: 'list', max: 40, count: { off: 20, type: 'i32' }, columns: [
    { name: 'srcX', label: 'Picture X', off: 28, type: 'i32' }, { name: 'srcY', label: 'Picture Y', off: 188, type: 'i32' },
    ...(isFade(rec) ? [] : [{ name: 'delay', label: 'Duration (1/60 s)', off: 348, type: 'i32', default: 10 }]),
    { name: 'picture', label: 'Picture', off: 508, type: 'i32', default: 1 }] },
  // the durations have another meaning for a crossfade between the two frames
  ...(isFade(rec) ? [['period', 'Length of a cycle (1/60 s)'], ['startA', 'First picture: change begins'], ['startB', 'Second picture: change begins'], ['endA', 'First picture: change ends'],
    ['endB', 'Second picture: change ends'], ['lowA', 'First picture: lowest opacity %'], ['lowB', 'Second picture: lowest opacity %'], ['highA', 'First picture: highest opacity %'], ['highB', 'Second picture: highest opacity %']]
    .map(([name, label], i) => i32(348 + 4 * i, name, label, { group: 'Crossfade' })) : []),
];
const animationTable = (id, title, help) => ({
  id, title, size: 668, max: 200, help, label: rec => `Picture ${rec.readInt32LE(508)}`, fields: animationFields, columns: ['x', 'y', 'w', 'h', 'layer', 'type'],
  create: () => buffer(668, { 0: 10, 12: 64, 16: 64, 20: 1, 24: 1, 348: 10, 508: 1 }),
});
const AREA_TYPES = { 1: 'Slope, up to the right', 2: 'Slope, down to the right', 3: 'Floor', 6: 'Ceiling', 4: 'Platform moving sideways', 5: 'Platform moving up and down', 7: 'Platform moving down, starts again at the top', 8: 'Platform moving up, starts again at the bottom' };
const needsNpc = rec => rec.readInt32LE(20) > 1 ? rec.readInt32LE(20) : 0; // the files have 1 for none
const footholdFields = rec => [
  ...box(),
  i32(16, 'type', 'Type', { enum: AREA_TYPES, help: 'A floor can be passed from below. A ceiling stops jumps [0045CAC0]. No original map has moving platforms' }),
  { ...i32(20, 'needsNpc', 'Only while this NPC is present', { ref: 'npc' }), get: r => needsNpc(r), set: (r, v) => { if (needsNpc(r) !== +v) r.writeInt32LE(+v || 1, 20); } },
  i32(24, 'depth', 'Depth shift', { help: 'Moves who stands here in front of (more) or behind (less) the scenery' }),
  ...([4, 5, 7, 8].includes(rec.readInt32LE(16)) ? [
    i32(28, 'from', 'Moves from'), i32(32, 'to', 'Moves to'), { name: 'speed', label: 'Speed', off: 44, type: 'f32' }, i32(48, 'layer', 'Drawn in layer'),
    i32(52, 'picX', 'Picture shift X'), i32(56, 'picY', 'Picture shift Y'), i32(60, 'picW', 'Picture width'), i32(64, 'picH', 'Picture height'),
    i32(68, 'srcX', 'X in the picture'), i32(72, 'srcY', 'Y in the picture'), i32(76, 'picture', 'Picture')].map(f => ({ ...f, group: 'Moving platform' }))
    : [{ name: 'unk28', label: 'Unknown 28', off: 28, type: 'hex', len: 52, hidden: true }]),
];
const footholds = {
  id: 'footholds', title: 'Ground', size: 80, max: 400, label: rec => AREA_TYPES[rec.readInt32LE(16)] ?? `Type ${rec.readInt32LE(16)}`, fields: footholdFields, columns: ['x', 'y', 'w', 'h', 'type'],
  create: () => buffer(80, { 8: 200, 12: 12, 16: 3, 20: 1 }),
};
const mapTables = [header, backgrounds, tileTable('tiles', 'Tiles', 5000, 'Drawn behind the characters.'), animationTable('animations', 'Animations', 'Drawn behind the characters.'), footholds,
  tileTable('tilesFront', 'Objects', 400, 'Drawn in front of or behind the characters: the lower edge decides.'), animationTable('animationsFront', 'Animated objects', 'Drawn in front of or behind the characters: the lower edge decides.')];
const MAP_LISTS = mapTables.slice(1);
const mapData = {
  id: 'mapData', title: 'Map', category: 'Maps', match: /^value\/mapdata_\.?[1-9]\d*\.dat$/i, tables: mapTables, // mapdata_0 has an older layout
  parse(buf, path) {
    if (buf.length < 68 || buf.readInt32LE(4) !== 1) throw new UserError(`${path} isn't a map`);
    const tables = { map: [buf.subarray(4, 44)] };
    let o = 68;
    MAP_LISTS.forEach((t, i) => {
      const n = buf.readInt32LE(44 + 4 * i);
      if (n < 0 || o + n * t.size > buf.length) throw new UserError(`${path} is too short for ${n} ${t.title.toLowerCase()}`);
      tables[t.id] = splitRecords(buf, o, n, t.size);
      o += n * t.size;
    });
    return { tables, tail: buf.subarray(o) };
  },
  build(doc) {
    const counts = Buffer.alloc(24);
    MAP_LISTS.forEach((t, i) => counts.writeInt32LE(doc.tables[t.id].length, 4 * i));
    return seal(Buffer.concat([Buffer.alloc(4), doc.tables.map[0], counts, ...MAP_LISTS.flatMap(t => doc.tables[t.id]), doc.tail]));
  },
};

// ---- MopRejenData_N.dat
const PORTAL = 88, OLD_PORTAL = 84;
const spawns = {
  id: 'spawns', title: 'NPCs and monsters', size: 24, max: 500, label: (rec, i, ctx) => ctx.name('npc', rec.readInt32LE(16)), columns: ['npc', 'x', 'y', 'w', 'h', 'respawn'],
  create: () => buffer(24, { 8: 56, 12: 40, 16: 1, 20: 30 }),
  fields: [i32(16, 'npc', 'NPC or monster', { ref: 'npc' }), i32(20, 'respawn', 'Seconds until it returns'), ...box()],
};
const portals = {
  id: 'portals', title: 'Portals', size: PORTAL, max: 10, label: (rec, i, ctx) => ctx.name('map', rec.readInt32LE(32)), columns: ['x', 'y', 'w', 'h'],
  create: () => buffer(PORTAL, { 8: 110, 12: 125, 16: 1, 32: 1 }),
  fields: [
    { name: 'destinations', label: 'Destinations', off: 32, type: 'i32', array: 3, ref: 'map', first: 1 },
    i32(16, 'count', 'Number of destinations', { help: 'The player gets a menu if there is more than one' }),
    i32(20, 'type', 'Type', { enum: { 0: 'Normal', 1: 'Kind 1', 2: 'Not while riding' } }),
    ...box(),
    { name: 'items', label: 'Needed items', off: 44, type: 'i32', array: 3, ref: 'item', first: 1, group: 'Conditions' },
    { name: 'itemCounts', label: 'Amounts', off: 56, type: 'i32', array: 3, first: 1, group: 'Conditions' },
    { name: 'quests', label: 'Needed quests', off: 68, type: 'i32', array: 3, ref: 'quest', first: 1, group: 'Conditions' },
    i32(80, 'mission', 'Mission', { flag: true, group: 'Conditions', help: 'Shows the name of the quest instead of the destination' }),
    i32(84, 'hiddenPortal', 'Hidden', { flag: true }),
    i32(24, 'unk24', 'Unknown 24', { hidden: true }), i32(28, 'unk28', 'Unknown 28', { hidden: true }),
  ],
};
const returnPoints = { id: 'returnPoints', title: 'Return points', size: 16, max: 10, create: () => buffer(16, { 8: 100, 12: 100 }), columns: ['x', 'y', 'w', 'h'], fields: box(), help: 'Where players appear.' };
const effects = {
  id: 'effects', title: 'Effects', size: 36, max: 20, columns: ['kind', 'x', 'y'], label: rec => `Kind ${rec.readInt32LE(20)}`, create: () => buffer(36, { 0: 10, 20: 100, 28: 10, 32: 360 }),
  help: 'The client only shows kinds 100 to 299. Lower numbers have no effect that could be found.',
  fields: [i32(20, 'kind', 'Kind'), i32(0, 'layer', 'Layer'), ...box(4),
    i32(24, 'unk24', 'Unknown 24', { hidden: true }), i32(28, 'unk28', 'Unknown 28', { hidden: true }), i32(32, 'unk32', 'Unknown 32', { hidden: true })],
};
const spawnTables = [spawns, portals, returnPoints, effects];
/** Reads the lists with this size of a portal, null if they don't end at the end of the file */
function readSpawnLists(buf, portalSize) {
  const lists = {};
  let o = 7;
  for (const t of spawnTables) {
    const size = t === portals ? portalSize : t.size;
    if (o + 2 > buf.length) return null;
    const n = buf.readUInt16LE(o);
    o += 2;
    if (o + n * size > buf.length) return null;
    lists[t.id] = splitRecords(buf, o, n, size);
    o += n * size;
  }
  return o === buf.length ? lists : null;
}
const mapSpawns = {
  id: 'mapSpawns', title: 'Spawns and portals', category: 'Maps', match: /^value\/moprejendata_\d+\.dat$/i, tables: spawnTables,
  parse(buf, path) {
    if (buf.length < 15 || buf[4] !== 9) throw new UserError(`${path} isn't a spawn file of version 9`);
    let tables = readSpawnLists(buf, PORTAL), old = null;
    if (!tables) {
      // 15 files have portals without the last field. The client always reads 88 bytes and gets nonsense from them [004124F0]
      tables = readSpawnLists(buf, OLD_PORTAL);
      if (!tables) throw new UserError(`${path} doesn't end where its lists do`);
      old = tables.portals;
      tables.portals = old.map(r => Buffer.concat([r, Buffer.alloc(PORTAL - OLD_PORTAL)]));
    }
    return { tables, old, head: buf.subarray(0, 7) };
  },
  build(doc) {
    // short portals stay short until one of them is changed, that corrects the file
    const p = doc.tables.portals, keep = doc.old && p.length === doc.old.length && p.every((r, i) => r.subarray(0, OLD_PORTAL).equals(doc.old[i]) && !r.readInt32LE(OLD_PORTAL));
    const parts = [doc.head];
    for (const t of spawnTables) {
      const count = Buffer.alloc(2);
      count.writeUInt16LE(doc.tables[t.id].length);
      parts.push(count, ...(t === portals && keep ? doc.old : doc.tables[t.id]));
    }
    return seal(Buffer.concat(parts));
  },
};

// ---- warp_N.dat: up to five lines shown when entering the map. warp_0NN.dat are the shorter Korean ones
const mapIntro = {
  id: 'mapIntro', title: 'Map intro', category: 'Maps', match: /^value\/warp_\d+\.dat$/i,
  tables: [{
    id: 'text', title: 'Text', single: true,
    fields: rec => {
      const korean = rec.length === 196, len = korean ? 37 : 47;
      return [i32(4, 'map', 'Map', { ref: 'map' }),
        ...Array.from({ length: 5 }, (_, i) => ({ name: `line${i + 1}`, label: `Line ${i + 1}`, off: 8 + i * len, type: 'str', len, wide: true, enc: korean ? 'cp949' : undefined, help: korean ? 'Begins with the colour: w white, r red' : undefined })),
        i32(0, 'unk0', 'Unknown 0', { hidden: true })];
    },
  }],
  parse(buf, path) {
    if (buf.length !== 196 && buf.length !== 244) throw new UserError(`${path} has ${buf.length} bytes, expected 244`);
    return { tables: { text: [buf] } };
  },
  build: doc => Buffer.from(doc.tables.text[0]),
};

// ---- MiniMapInfo.dat [004E6550]: record N is map N, record N + 500 its large picture
const miniMaps = {
  id: 'miniMaps', title: 'Minimaps', category: 'Maps', match: 'client/MiniMapInfo.dat',
  help: 'Where the minimap of a map is in the pictures 0_minimappic_N_8b.dat. The large version of map N is record N + 500.',
  tables: [{
    id: 'records', title: 'Minimaps', size: 220, fixed: true, key: 'id', columns: ['picture', 'width', 'height'],
    label: (rec, i, ctx) => ctx.name('map', rec.readInt32LE(0)) || (rec.readInt32LE(0) > 500 && ctx.name('map', rec.readInt32LE(0) - 500) ? `${ctx.name('map', rec.readInt32LE(0) - 500)} (large)` : ''),
    fields: [
      i32(0, 'id', 'Id', { readonly: true }), i32(8, 'picture', 'Picture', { help: 'Number of 0_minimappic_N_8b.dat, 0 = no minimap' }),
      i32(172, 'width', 'Width'), i32(176, 'height', 'Height'), i32(180, 'originX', 'Picture X', { group: 'Large map' }), i32(184, 'originY', 'Picture Y', { group: 'Large map' }),
      { name: 'parts', label: 'Parts from left to right', type: 'list', max: 8, count: { off: 4, type: 'i32' }, columns: [
        { name: 'x', label: 'X', off: 12, type: 'i32', stride: 16 }, { name: 'y', label: 'Y', off: 16, type: 'i32', stride: 16 },
        { name: 'w', label: 'Width', off: 20, type: 'i32', stride: 16 }, { name: 'h', label: 'Height', off: 24, type: 'i32', stride: 16 }, { name: 'shown', label: 'Shown width', off: 140, type: 'i32' }] },
      { name: 'unk188', label: 'Unknown 188', off: 188, type: 'hex', len: 32, hidden: true },
    ],
  }],
  parse(buf, path) {
    if (!buf.length || buf.length % 220) throw new UserError(`${path} doesn't consist of 220 byte records`);
    return { tables: { records: splitRecords(buf, 0, buf.length / 220, 220) } };
  },
  build: doc => Buffer.concat(doc.tables.records),
};

const npcVillages = recordFile({
  id: 'npcVillages', title: 'NPC villages', category: 'Maps', match: 'value/NpcVillageIdx.dat', size: 4, header: 4, countOff: 0, checksum: false,
  help: 'Pairs of an NPC and a map. No use of this file was found in the client, the meaning follows from the values.',
  key: (rec, i) => i, label: (rec, i, ctx) => ctx.name('npc', rec.readUInt16LE(0)), columns: ['npc', 'map'],
  fields: [{ name: 'npc', label: 'NPC', off: 0, type: 'u16', ref: 'npc' }, { name: 'map', label: 'Map', off: 2, type: 'u16', ref: 'map' }],
});

export default [names, koreanNames, mapData, mapSpawns, mapIntro, miniMaps, npcVillages];
