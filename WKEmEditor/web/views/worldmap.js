// The world map: the picture of every area with the buttons of its maps, which can be dragged.
import { edit, editMany, get, linkTo, nameOf, on, picUrl, setValues } from '../core/api.js';
import { pick, refInput } from '../core/picker.js';
import { attempt, clear, h, menu } from '../core/ui.js';
import { replaceButton } from '../core/image-edit.js';

const INDEX = 'value/WorldMap/WorldMapIndex.dat', BUTTONS = 'value/WorldMap/WorldMapBtn.dat', OVERVIEW = 'value/WorldMap/0_PopupWorldMapReForm.dat', TABLE = 'records';
// Town and picture of every area, see server/formats/misc-worldmap.js
const AREAS = [[197, 197], [222, 222], [303, 303], [323, 303], [39, 39], [37, 39], [385, 385], [54, 39], [57, 57]];
// Buttons of the overview after the background, by town [00575B50]
const REGIONS = [197, 222, 303, 39, 385, 57];
const W = 800, H = 600, SIZE = 23, MAX_BUTTON = 500;
const picOf = area => `picdata/0_worldmappic_${AREAS[area][1]}.dat`;
const mapName = id => nameOf('map', id).replace(/^\d+_/, '') || `Map ${id}`;
const clamp = (v, max) => Math.max(0, Math.min(max, Math.round(v)));

const css = `
.wmap-stage { position: relative; flex: none; background-repeat: no-repeat; user-select: none; border: 1px solid var(--line); }
.wmap-dot { position: absolute; padding: 0; min-height: 0; border: 2px solid #fff; border-radius: 50%; background: #b3126f; color: #fff; font-size: 10px; line-height: 1; justify-content: center; box-shadow: 0 0 0 1px #000a; touch-action: none; cursor: grab; }
.wmap-dot:hover:not(:disabled) { border-color: #ffe58a; }
.wmap-dot.other { background: #5b6568; }
.wmap-dot.on { background: #fff; color: #b3126f; border-color: #b3126f; z-index: 2; }
.wmap-dot.region { border-radius: 4px; background: #b3126fcc; font-size: 12px; }
.wmap-line { display: grid; grid-template-columns: 44px 1fr 34px; gap: 8px; padding: 4px 10px; width: 100%; border: 0; border-radius: 0; background: none; text-align: left; }
.wmap-line.on { background: var(--accent-bg); }`;

export default {
  id: 'worldmap', title: 'World map', order: 11,
  async mount(el, params) {
    let area = 4, selected = null, areas = [], places = new Map(), regions = [];
    const tabs = h('div.tabs', { role: 'tablist' }), side = h('div.side'), main = h('div.main');
    el.append(h('style', {}, css), h('div', { style: { height: '100%', display: 'grid', gridTemplateRows: 'auto minmax(0, 1fr)' } }, tabs, h('div.split', {}, side, main)));

    async function load() {
      const [a, b, o] = await Promise.all([get('rows', { path: INDEX, cols: '*' }), get('rows', { path: BUTTONS, cols: 'x,y' }), get('rows', { path: OVERVIEW, table: 'buttons', cols: '*' }).catch(() => ({ rows: [] }))]);
      areas = a.rows.map(r => r.values.maps);
      places = new Map(b.rows.map(r => [r.key, r.values]));
      regions = o.rows.slice(1, 1 + REGIONS.length);
    }
    const maps = () => areas[area];
    const setMaps = (list, label) => setValues(INDEX, TABLE, area, { maps: list }, label);
    const place = (id, x, y) => setValues(BUTTONS, TABLE, id, { x: clamp(x, W - SIZE), y: clamp(y, H - SIZE) }, `Move the button of ${mapName(id)}`);
    const choose = id => { selected = id; draw(); };
    const open = (a, id = null) => { area = a; selected = id; history.replaceState(null, '', a === null ? '#/worldmap/all' : `#/worldmap/${a}${id === null ? '' : `/${id}`}`); draw(); };

    /** Dragging; a press without movement is a click */
    function draggable(b, { x, y, onmove, onclick }) {
      b.addEventListener('pointerdown', e => {
        if (e.button) return;
        const sx = e.clientX, sy = e.clientY;
        let moved = false, nx = x, ny = y;
        b.setPointerCapture(e.pointerId);
        const move = ev => {
          if (!moved && Math.hypot(ev.clientX - sx, ev.clientY - sy) < 3) return;
          moved = true;
          nx = x + ev.clientX - sx; ny = y + ev.clientY - sy;
          b.style.left = `${nx}px`; b.style.top = `${ny}px`;
        };
        const stop = ev => {
          b.removeEventListener('pointermove', move); b.removeEventListener('pointerup', stop); b.removeEventListener('pointercancel', stop);
          if (moved && ev.type === 'pointerup') attempt(async () => { try { await onmove(nx, ny); } finally { draw(); } });
          else if (moved) draw();
          else onclick();
        };
        b.addEventListener('pointermove', move); b.addEventListener('pointerup', stop); b.addEventListener('pointercancel', stop);
      });
      b.addEventListener('keydown', e => {
        const d = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[e.key];
        if (d) { e.preventDefault(); const n = e.shiftKey ? 10 : 1; attempt(() => onmove(x + d[0] * n, y + d[1] * n)); }
        else if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); onclick(); }
      });
      return b;
    }

    async function addMap(x, y) {
      const id = await pick('map');
      if (!id) return;
      if (id >= MAX_BUTTON) throw new Error(`Only maps with an id below ${MAX_BUTTON} can have a button`);
      const where = areas.findIndex(list => list.some(m => m.map === id));
      if (where >= 0) { open(where, id); throw new Error(`${mapName(id)} is already here, a map can only be in one area`); }
      const number = Math.max(0, ...maps().map(m => m.number)) + 1;
      const ops = [{ path: INDEX, ops: [{ op: 'set', table: TABLE, index: area, values: { maps: [...maps(), { map: id, number }] } }] }];
      const old = places.get(id);
      if (x !== undefined || !old.x && !old.y) ops.push({ path: BUTTONS, ops: [{ op: 'set', table: TABLE, index: id, values: { x: clamp(x ?? W / 2, W - SIZE), y: clamp(y ?? H / 2, H - SIZE) } }] });
      selected = id;
      await editMany(ops, `Add ${mapName(id)} to the world map`);
    }
    const removeMap = id => setMaps(maps().filter(m => m.map !== id), `Remove ${mapName(id)} from the world map`);
    async function moveTo(id, target) {
      const m = maps().find(x => x.map === id);
      const number = areas[target].some(x => x.number === m.number) ? Math.max(0, ...areas[target].map(x => x.number)) + 1 : m.number, from = area;
      area = target;
      await edit(INDEX, [{ op: 'set', table: TABLE, index: from, values: { maps: areas[from].filter(x => x.map !== id) } }, { op: 'set', table: TABLE, index: target, values: { maps: [...areas[target], { map: id, number }] } }], `Move ${mapName(id)} to ${mapName(AREAS[target][0])}`);
    }

    function draw() {
      clear(tabs, h('button', { role: 'tab', class: area === null ? 'on' : '', 'aria-selected': String(area === null), onclick: () => open(null) }, 'Overview'),
        AREAS.map(([town], i) => h('button', { role: 'tab', class: area === i ? 'on' : '', 'aria-selected': String(area === i), onclick: () => open(i) }, mapName(town))));
      area === null ? drawOverview() : drawArea();
    }
    function drawOverview() {
      const names = i => mapName(REGIONS[i]);
      clear(side, h('div.scroll', {}, h('p.pad.muted', {}, 'The map of the whole world. Its buttons open the areas.'), regions.map((r, i) => h('button.wmap-line', { onclick: () => open(AREAS.findIndex(a => a[0] === REGIONS[i])) }, h('span.muted.num', {}, String(REGIONS[i])), names(i)))));
      clear(main, h('div.pad.col', {}, h('div.wmap-stage', { style: { width: '1024px', height: '768px', backgroundImage: `url("${picUrl('picdata/0_PopupWorldMap.dat')}")` } },
        regions.map((r, i) => draggable(h('button.wmap-dot.region', { title: `${names(i)}. Drag to move`, style: { left: `${r.values.x}px`, top: `${r.values.y}px`, width: `${r.values.w}px`, height: `${r.values.h}px` } }, names(i)), {
          x: r.values.x, y: r.values.y, onclick: () => open(AREAS.findIndex(a => a[0] === REGIONS[i])),
          onmove: (x, y) => { const nx = clamp(x, 1024 - r.values.w), ny = clamp(y, 768 - r.values.h); return setValues(OVERVIEW, 'buttons', r.index, { x: nx, y: ny, hitX: r.values.hitX + nx - r.values.x, hitY: r.values.hitY + ny - r.values.y }, `Move the button of ${names(i)}`); },
        }))), h('div.row', {}, replaceButton({ path: 'picdata/0_PopupWorldMap.dat', x: 0, y: 0, w: 1024, h: 768 }))));
    }
    function drawArea() {
      const list = maps(), scroll = side.querySelector('.scroll')?.scrollTop ?? 0, sx = main.scrollLeft, sy = main.scrollTop;
      const focused = main.contains(document.activeElement) ? document.activeElement.dataset.map : null;
      const context = id => e => { choose(id); menu(e, [linkTo('map', id) && { label: 'Open the map', run: () => { location.hash = linkTo('map', id); } }, ...AREAS.map(([t], i) => i !== area && { label: `Move to ${mapName(t)}`, run: () => moveTo(id, i) }), null, { label: 'Remove from the world map', danger: true, run: () => removeMap(id) }]); };
      clear(side, h('div.bar', {}, h('span.muted.grow', {}, `${list.length} maps`), h('button', { onclick: () => attempt(() => addMap()) }, 'Add map…')),
        h('div.scroll.grow', {}, list.map(m => h('button.wmap-line', { class: m.map === selected ? 'on' : '', onclick: () => choose(m.map), oncontextmenu: context(m.map) }, h('span.muted.num', {}, String(m.map)), mapName(m.map), h('span.muted.num', {}, String(m.number)))), !list.length && h('p.empty', {}, 'This area has no maps.')));
      side.querySelector('.scroll').scrollTop = scroll;
      // other areas on the same picture are shown too, the game draws only the maps of the own area
      const others = AREAS.flatMap(([, p], i) => i !== area && p === AREAS[area][1] ? areas[i].map(m => ({ ...m, area: i })) : []);
      const dot = m => { const p = places.get(m.map); return p && draggable(h('button.wmap-dot', {
        class: `${m.map === selected ? 'on' : ''} ${m.area !== undefined ? 'other' : ''}`, dataset: { map: m.map }, title: `${mapName(m.map)}${m.area !== undefined ? ` (${mapName(AREAS[m.area][0])})` : ''}`, 'aria-label': mapName(m.map),
        style: { left: `${p.x}px`, top: `${p.y}px`, width: `${SIZE}px`, height: `${SIZE}px` }, oncontextmenu: m.area === undefined ? context(m.map) : null,
      }, String(m.map)), { x: p.x, y: p.y, onmove: (x, y) => { if (m.area === undefined) selected = m.map; return place(m.map, x, y); }, onclick: () => m.area !== undefined ? open(m.area, m.map) : choose(m.map) }); };
      const stage = h('div.wmap-stage', { style: { width: `${W}px`, height: `${H}px`, backgroundImage: `url("${picUrl(picOf(area))}")` }, oncontextmenu: e => {
        if (e.target !== stage) return;
        const r = stage.getBoundingClientRect(), x = e.clientX - r.left - SIZE / 2, y = e.clientY - r.top - SIZE / 2;
        menu(e, [{ label: 'Add a map here…', run: () => addMap(x, y) }, selected !== null && { label: `Move ${mapName(selected)} here`, run: () => place(selected, x, y) }]);
      } }, others.map(dot), list.map(dot));
      clear(main, h('div.pad.col', {}, details(list), stage, h('div.row', {}, replaceButton({ path: picOf(area), x: 0, y: 0, w: W, h: H }, 'Replace background…'), h('span.muted', {}, 'Drag a button to move it, or use the arrow keys. The dots and lines behind the buttons are part of the background.'))));
      main.scrollLeft = sx; main.scrollTop = sy;
      if (focused) main.querySelector(`[data-map="${focused}"]`)?.focus({ preventScroll: true });
    }
    function details(list) {
      const at = list.findIndex(m => m.map === selected);
      if (at < 0) return h('div.panel', {}, h('span.muted', {}, 'Choose a map in the list or on the picture.'));
      const m = list[at], p = places.get(m.map), link = linkTo('map', m.map);
      const change = (values, label) => attempt(async () => { try { await setMaps(list.with(at, { ...m, ...values }), label); } catch (e) { draw(); throw e; } });
      const number = (text, value, max, run) => h('label.row', {}, text, h('input', { type: 'number', value, min: 0, max, style: { width: '76px' }, onchange: e => run(+e.target.value) }));
      return h('div.panel.row', { style: { gap: '16px' } }, h('span.row', {}, 'Map', refInput('map', m.map, id => {
        if (list.some(x => x.map === id)) { draw(); return attempt(() => { throw new Error('This map is already in the area'); }); }
        selected = id; change({ map: id }, `Replace ${mapName(m.map)} on the world map`);
      })), p && number('X', p.x, W - SIZE, v => attempt(() => place(m.map, v, p.y))), p && number('Y', p.y, H - SIZE, v => attempt(() => place(m.map, p.x, v))),
        h('span', { title: 'Finds the map of a mission target, unique within the area' }, number('Number', m.number, 65535, v => change({ number: v }, `Number of ${mapName(m.map)}`))),
        link && h('a', { href: link }, 'Open the map'), h('button.danger', { onclick: () => attempt(() => removeMap(m.map)) }, 'Remove'));
    }

    const go = p => { area = p[0] === 'all' ? null : AREAS[p[0]] ? +p[0] : area ?? 4; selected = p[1] ? +p[1] : null; draw(); };
    await load();
    go(params);
    return { update: go, dispose: on('change', () => attempt(async () => { await load(); draw(); })) };
  },
};
