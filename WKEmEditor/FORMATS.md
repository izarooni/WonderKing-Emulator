# How the editor is put together

No dependencies and no build step: Node 22+ on the server, plain ES modules in the browser. `node server/main.js` starts it.

`node tools/browser.mjs <url> --step "js" --out shot.png` drives a headless Chrome for checking the page. Use a server started with `--dry`.

| Path | What it is |
|---|---|
| `server/workspace.js` | All files, staged changes, undo, save (with backups), deploy to the game |
| `server/schema.js` | The table engine: records, fields, lists |
| `server/documents.js` | Opens files with their format, runs record operations, names of ids, "used by" |
| `server/images.js` | Texture codec (A1R5G5B5, A4R4G4B4, DXT1, DXT5, PNG) |
| `server/formats/*.js` | Every module's default export is a format or an array of them. Picked up automatically |
| `server/api/*.js` | Default export `app => { app.get('/api/x', ({ query }) => object) }`. Picked up automatically |
| `web/core/*.js` | Shared browser code: `api`, `ui`, `grid`, `form`, `picker`, `clipboard` |
| `web/views/*.js` | One view each. Picked up automatically |
| `test/*.test.js` | `node --test` |

## Files

Paths begin with a root: `value/baseitemdata.dat`, `picdata/npcpic_45.dat`, `sound/bgm1.mp3`, `client/SubSct3.dat`
(`client/` is the top level of the game folder). `ws.read(path)` gives the decoded content **including staged changes**; never
modify that buffer. Most `value` files of the game are XOR 0xC5. The server's folder can have them like that or decoded: `workspace.js`
recognizes it by `base*data.dat`, and takes care of it while reading, saving and deploying.

Nothing is written until Save. Save writes `value/` to the server's folder and everything else to `work/overlay`. Only Deploy
touches the game folder. Everything that is overwritten is copied to `work/backup` first.

`npcdataSum.dat` and `wearitemdataSum.dat` have their checksum in another file, `npcdataH.dat` and `wearitemdataH.dat`. If it is
wrong, the client deletes them. `ws.commit` corrects it and Deploy copies both.

## Formats

```js
import { recordFile } from '../schema.js';
export default recordFile({
  id: 'items', title: 'Items', category: 'Game data', match: 'value/baseitemdata.dat', // string, RegExp or array of them
  version: 1, size: 932,          // int32 checksum, uint8 version, int32 count, records. header/countOff/countType/checksum change that
  key: 'id', label: 'name',       // field names, or (rec, index, ctx) => value
  names: { type: 'item' },        // this file names the ids of that type: map npc item skill quest pet
  columns: ['level'],             // for generic lists
  fields: [ ... ],
});
```

Any other file: `{ id, title, category, match, tables: [table], parse(buf, path, ctx), build(doc, path, ctx) }`. `parse` returns
`{ tables: { tableId: [Buffer, ...] }, ...anything build needs }` and `build` returns the whole file. A header is a table with
`single: true` and one record; `fixed: true` means records can be changed but not added or removed. A table has
`{ id, title, size, fields, key, label, columns, max, create(records, ctx) }`. `create` makes a blank record (default: zeros).
`fields` may be `(rec, ctx) => [...]` if the layout depends on the record; `normalize(rec, changedField)` may return a repaired record
(for example another length). `seal(buf)` from `binary.js` writes the checksum. Add `noRefs: true` to leave a format out of "used by".

Rules: `build(parse(file))` must give the same bytes for every file (compressed files: the same decompressed bytes). Bytes with an
unknown meaning stay as they are and are listed as `hidden: true` fields named `unk<offset>`, not left out.

### Fields

`{ name, label, off, type, group, help, hidden, readonly }` with type `u8 i8 u16 i16 u32 i32 f32`, `str` (+`len`, `enc: 'cp949'`), `hex` (+`len`), and

- `ref: 'item'` the value is an id of that type (0 = none). Gives the picker, the name, the link and "used by"
- `enum: ['No', 'Yes']` or `{ 2: 'Shop' }`; `flag: true` for a checkbox (0/1); `bit: 3` for one bit
- `array: 5` (+`stride`, `names: ['STR', ...]`, `first`) several values under one name
- `type: 'list', max, count: { off, type }, columns: [{ name, label, off, type, ref, stride, default }]` rows made of parallel arrays or an
  array of structs. Without `count`, trailing empty rows are left out
- `get(rec)` / `set(rec, value)` for anything else

Names are camelCase and stable: views and tests use them. Labels are what a person reads: sentence case, no jargon.

## Browser

```js
export default {
  id: 'items', title: 'Items', order: 30,                 // url #/items/...; a line is drawn in the menu when order / 100 changes
  async mount(el, params, ) { ...; return { update(params) {}, dispose() {} } },  // both optional
};
```

`params` are the parts of the url after the id. With `update` the view stays when only params change. Elements with a `dispose()`
(grid, form) are released automatically when the view goes away. Link types with `routes.item = id => '#/items/' + id`.

- `core/api.js`: `get(route, params)`, `post(route, body, params)`, `edit(path, ops, label)`, `editMany([{path, ops}], label)`,
  `setValues(path, table, index, values, label)`, `on('change', fn)`, `picUrl(path)`, `nameOf(type, id)`, `routes`, `linkTo`
- `core/ui.js`: `h('div.cls', props, ...children)`, `clear`, `attempt(fn)` (shows errors), `toast`, `dialog`, `confirm`, `prompt`, `menu`, `chooseFiles`
- `core/grid.js`: `recordGrid({...})` list with cut/copy/paste/duplicate/add/delete. `core/form.js`: `recordForm({ path, table, index, only, skip })`
- `core/picker.js`: `pick(type, current)`, `refInput(type, value, onchange)`

Every change goes through `edit`/`post`, so it is staged, undoable and saved with everything else. After a change, `on('change')` fires in all views;
redraw from there. Use the CSS variables and classes of `style.css`; put CSS only one view needs in that view with a class prefix.
Both light and night must work; a canvas which uses colours of the theme redraws on `on('theme', fn)`.

## Routes of the server

`GET files, doc?path, rows?path&table&q&cols&offset&limit&hex, row?path&table&index, names?types, refs?type&id, raw?path, hex?path&offset&length,
status, config, deploy, find?path&hex|text, pics, pic?path&format&x&y&w&h&max, pixels, picinfo, picusers, picsearch, effects, effect?id, npc-quests?npc` and `POST edit, raw?path, file, checksum, undo, redo, revert, save, deploy, pic?path&x&y&w&h&size`
(all below `/api/`). POST needs the header `X-WKEM: 1`; `core/api.js` sets it. Edit operations are described at `Documents.edit`.
