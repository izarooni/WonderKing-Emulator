// Stock of an NPC [00412020]. A shop has no id of its own, it belongs to the NPC with that id.
import { recordFile } from '../schema.js';

const stock = (name, label, help, base, level) => ({
  name, label, help, type: 'list', max: 150, count: { off: base, type: 'i32' }, columns: [
    { name: 'item', label: 'Item', off: base + 4, type: 'i32', ref: 'item' },
    { name: 'bundle', label: 'Bundle size', off: base + 604, type: 'i32', default: 1 },
    { name: 'price', label: 'Price', off: base + 1204, type: 'i32' },
    ...(level ? [{ name: 'level', label: 'Level', off: base + 1804, type: 'i32' }] : []),
  ],
});

export default recordFile({
  id: 'shops', title: 'Shops', category: 'Game data', match: 'value/baseshopdata.dat', version: 10, size: 4212,
  key: 'npc', label: (rec, i, ctx) => ctx.name('npc', rec.readInt32LE(0)), columns: ['npc'],
  fields: [
    { name: 'npc', label: 'NPC', off: 0, type: 'i32', ref: 'npc' },
    stock('stock', 'Stock', undefined, 4, true),
    // [005866E0], empty for every NPC
    stock('petStock', 'Pet shop stock', 'Second stock for the pet shop window. No NPC of the game uses it.', 2408, false),
  ],
});
