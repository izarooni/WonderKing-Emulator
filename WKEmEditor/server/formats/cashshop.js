// Client_BillingItemData.dat [00415200], the products of the Item Mall. The server reads the same file (CashCatalogue).
import { recordFile } from '../schema.js';
import { fillGaps, guardIds } from '../gaps.js';

/** [005D3900] */
export const DURATIONS = ['Unlimited', '1 day', '7 days', '30 days', '90 days', '30 minutes', '1 hour', '3 hours', '6 hours'];
export const CATEGORIES = ['Clothes and looks', 'Functions', 'Packages', 'Pets', 'Mounts'];
export const CLOTHES = ['None', 'Hat', 'Shirt or suit', 'Pants or skirt', 'Shoes', 'Gloves', 'Cape or wings', 'Glasses or face paint', 'Face', 'Hair', 'Ring or bracelet'];

const f = (group, off, name, label, type, more) => ({ name, label, off, type, group, ...more });
const head = [
  f('Product', 0, 'id', 'Product id', 'u16'),
  f('Product', 2, 'item', 'Item', 'u16', { ref: 'item', help: 'Must be a paid item. Every item can be sold only once' }),
  f('Product', 4, 'category', 'Category', 'u8', { enum: CATEGORIES }),
  f('Product', 5, 'part', 'Part', 'u8', { enum: CLOTHES, help: 'For clothes and looks. Other categories have their own numbers here' }),
  f('Product', 6, 'year', 'On sale since: year', 'u16'), f('Product', 8, 'month', 'Month', 'u16'), f('Product', 10, 'day', 'Day', 'u16'),
  f('Product', 12, 'mark1', 'Mark 1', 'u8', { flag: true, help: 'Set for 31 products like gacha stones and Halloween items, probably popular or recommended' }),
  f('Product', 13, 'mark2', 'Mark 2', 'u8', { flag: true, help: 'Set for 57 products, nearly all of the last months, probably new' }),
];
const choose = f('Prices', 14, 'chooseBy', 'Options differ by', 'u8', { enum: ['Amount', 'Time', '2'], help: 'How the client finds the chosen option [005D4860]' });
const options = off => ({ name: 'options', label: 'What can be bought', type: 'list', max: 5, group: 'Prices', help: 'The list ends at the first price of 0', columns: [
  { name: 'duration', label: 'Valid for', off, type: 'u8', stride: 11, enum: DURATIONS }, { name: 'quantity', label: 'Amount', off: off + 1, type: 'u16', stride: 11, default: 1 },
  { name: 'price', label: 'Price', off: off + 3, type: 'i32', stride: 11, default: 1000 }, { name: 'extra', label: 'Unknown', off: off + 7, type: 'i32', stride: 11 }] });
const content = (off, stride) => [{ name: 'item', label: 'Item', off: off + 1, type: 'u16', stride, ref: 'item' }, { name: 'quantity', label: 'Amount', off: off + 3, type: 'u16', stride, default: 1 },
  { name: 'duration', label: 'Valid for', off, type: 'u8', stride, enum: DURATIONS }];
const today = rec => { const d = new Date(); rec.writeUInt16LE(d.getFullYear(), 6); rec.writeUInt16LE(d.getMonth() + 1, 8); rec.writeUInt16LE(d.getDate(), 10); };
const freeId = records => { const used = new Set(records.map(r => r.readUInt16LE(0))); let id = 2001; while (used.has(id)) id++; return id; };

const shop = guardIds(guardIds(recordFile({
  id: 'cashShop', title: 'Cash shop', category: 'Game data', match: 'value/Client_BillingItemData.dat', version: 20, size: 219, max: 1023,
  key: 'id', label: (r, i, ctx) => ctx?.name?.('item', r.readUInt16LE(2)) ?? '', columns: ['item', 'category', 'part'],
  help: 'Up to 1023 products. The client stops with an error if two products sell the same item.',
  create(records) {
    const rec = Buffer.alloc(219);
    rec.writeUInt16LE(freeId(records), 0);
    today(rec);
    rec[14] = 1; rec.writeUInt16LE(1, 24); rec.writeInt32LE(1000, 26);
    return rec;
  },
  fields: fillGaps(219, [
    ...head,
    choose,
    options(23),
    f('Prices', 16, 'discount', 'Discount in tenths', 'u8', { help: '3 is 30 % off, rounded down to a multiple of 100' }),
    f('Prices', 17, 'discountYear', 'Until: year', 'u16', { help: 'Last day of the discount' }), f('Prices', 19, 'discountMonth', 'Month', 'u16'), f('Prices', 21, 'discountDay', 'Day', 'u16'),
    { name: 'contents', label: 'Contents of the package', type: 'list', max: 10, count: { off: 15, type: 'u8' }, group: 'Contents', columns: content(78, 5) },
    f('Contents', 128, 'isChest', 'Is a chest', 'u8', { flag: true, help: 'Gives one of the rewards below' }),
    { name: 'rewards', label: 'Rewards of the chest', type: 'list', max: 10, group: 'Contents', columns: [...content(129, 9), { name: 'weight', label: 'Chance %', off: 134, type: 'f32', stride: 9, default: 10 }] },
  ]),
}), { min: 0, max: 65535, field: 'item', why: 'The client stops with an error if two products sell the same item.' }), { max: 65535, why: 'A purchase names the product by its id.' });

const old = recordFile({
  id: 'oldCashShop', title: 'Cash shop of 2007', category: 'Unused', match: /^value\/Client_BillingItemData_\d+\.dat$/i, version: 20, size: 100,
  key: 'id', label: (r, i, ctx) => ctx?.name?.('item', r.readUInt16LE(2)) ?? '', columns: ['item', 'category', 'part'], noRefs: true,
  help: 'Left over from an earlier version. The game only loads Client_BillingItemData.dat.',
  fields: fillGaps(100, [...head.filter(x => x.name !== 'mark2'), { ...choose, off: 13 }, options(15)]),
});
old.noRefs = true;

export default [shop, old];
