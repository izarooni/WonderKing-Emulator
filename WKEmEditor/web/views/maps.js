// The maps: list, the map itself with everything in it, and a panel for what is selected.
import { get, linkTo, nameOf, on, picUrl, post, routes } from '../core/api.js';
import { attempt, clear, confirm, debounce, dialog, h, menu, toast } from '../core/ui.js';
import { recordForm } from '../core/form.js';
import { spriteThumb } from '../core/sprite.js';
import { KINDS, LAYERS, MapModel, keyOf, parseKey } from '../core/map-model.js';
import { MapCanvas } from '../core/map-canvas.js';
import { isTransparent, picturePath } from '../core/map-render.js';
import * as actions from '../core/map-actions.js';

routes.map = id => `#/maps/${id}`;
const KIND_NAMES = ['', 'Special', 'Mission'];
const NPCS = 'value/basenpcstatdata.dat';
const STORE = 'wkem-map-view';

const css = `
.mapv{display:grid;grid-template-columns:232px minmax(0,1fr) 348px;height:100%}
.mapv>*{min-width:0;min-height:0}
.mapv-side{display:flex;flex-direction:column;background:var(--panel);border-right:1px solid var(--line)}
.mapv-list{overflow:auto;flex:1;min-height:0;padding:4px}
.mapv-list button{display:grid;grid-template-columns:34px minmax(0,1fr) auto;width:100%;text-align:left;gap:6px;border:0;background:none;padding:3px 6px;min-height:26px}
.mapv-list button>span{overflow:hidden;text-overflow:ellipsis}
.mapv-list button:hover{background:color-mix(in srgb,var(--text) 6%,transparent)}.mapv-list button.on{background:var(--accent-bg)}
.mapv-list small{color:var(--muted);font-size:11px}
.mapv-stage{display:grid;grid-template-rows:auto minmax(0,1fr) auto}
.mapv-stage>.bar{background:var(--panel);padding:6px 8px;position:relative;z-index:2}
.mapv-status{display:flex;gap:14px;padding:3px 10px;border-top:1px solid var(--line);background:var(--panel);color:var(--muted);font-size:12px;white-space:nowrap;overflow:hidden}
.mapv-panel{display:flex;flex-direction:column;border-left:1px solid var(--line);background:var(--panel)}
.mapv-panel>.body{overflow:auto;flex:1;min-height:0;padding:12px}
.mapv-pop{position:relative}.mapv-pop>summary{list-style:none;cursor:pointer;border:1px solid var(--line-strong);border-radius:var(--r);padding:3px 10px;background:var(--raised);min-height:28px}
.mapv-pop>summary::-webkit-details-marker{display:none}
.mapv-pop>div{position:absolute;top:32px;left:0;background:var(--raised);border:1px solid var(--line-strong);border-radius:var(--r);padding:8px 10px;box-shadow:0 8px 28px #0004;display:grid;grid-template-columns:auto auto auto;gap:5px 12px;align-items:center;width:max-content}
.mapv-items{display:grid}.mapv-items button{display:grid;grid-template-columns:30px minmax(0,1fr) auto;border:0;background:none;text-align:left;gap:8px;min-height:32px;padding:2px 6px;content-visibility:auto;contain-intrinsic-height:32px}
.mapv-items button.on{background:var(--accent-bg)}.mapv-items button>span{overflow:hidden;text-overflow:ellipsis}
.mapv-panel .form .fields{grid-template-columns:repeat(auto-fill,minmax(130px,1fr))}.mapv-panel .form .field:has(>.ref){grid-column:1/-1}
.mapv .crop{width:100%;height:120px;border-radius:var(--r)}
.mapv details.more>summary{cursor:pointer;font-weight:600;padding:4px 0}
@media (max-width:1100px){.mapv{grid-template-columns:190px minmax(0,1fr) 290px}}
@media (max-width:800px){.mapv{grid-template-columns:minmax(0,1fr);grid-template-rows:150px minmax(260px,1fr) minmax(200px,1fr);overflow:auto}.mapv-side,.mapv-panel{border:0;border-block:1px solid var(--line)}}
`;

const stored = (() => { try { return JSON.parse(localStorage.getItem(STORE)) ?? {}; } catch { return {}; } })();
const state = {
  visible: new Set(stored.visible ?? LAYERS.map(l => l[0]).filter(l => l !== 'ground' && l !== 'effects')), locked: new Set(stored.locked ?? ['background']),
  names: stored.names ?? true, playing: stored.playing ?? !matchMedia('(prefers-reduced-motion: reduce)').matches, snap: stored.snap ?? 1,
};
let lastMap = stored.map ?? 303 /* Elgaill Town */;
const remember = () => { try { localStorage.setItem(STORE, JSON.stringify({ ...state, visible: [...state.visible], locked: [...state.locked], map: lastMap })); } catch { /* private window */ } };
const release = el => { for (const x of el.querySelectorAll('*')) x.dispose?.(); };

/** The panel of the NPC views, if they are there */
async function npcDetails(id) {
  try { return (await import('../core/npc-panel.js')).npcPanel(id, { compact: true }); }
  catch (e) { console.warn(e); return h('div.col', {}, h('div.row', {}, spriteThumb('npc', id, 80), h('h3', {}, nameOf('npc', id) || `NPC ${id}`)), linkTo('npc', id) && h('a', { href: linkTo('npc', id) }, 'Stats, drops, shop and quests')); }
}

async function mount(el, params) {
  let maps = [], model = null, tab = 'details', contents = 'spawns', shownKey = '', loading = 0, gone = false, pending = null, wanted = null;
  const search = h('input.grow', { type: 'search', placeholder: 'Map name or id', 'aria-label': 'Find a map', oninput: debounce(() => drawList(), 80), onkeydown: e => { if (e.key === 'Enter' || e.key === 'ArrowDown') { e.preventDefault(); const b = list.querySelector('button'); e.key === 'Enter' ? b?.click() : b?.focus(); } } });
  const list = h('div.mapv-list', { onkeydown: e => {
    const b = document.activeElement.closest('.mapv-list button');
    if (e.key === 'ArrowDown') { e.preventDefault(); b?.nextElementSibling?.focus(); } else if (e.key === 'ArrowUp') { e.preventDefault(); (b?.previousElementSibling ?? search).focus(); }
    else if (e.key === 'F2' && b) attempt(() => rename(+b.dataset.id)); else if (e.key === 'Delete' && b) attempt(() => removeMap(+b.dataset.id));
  } });
  const side = h('div.mapv-side', {}, h('div.bar', {}, search, h('button', { title: 'Add a map as a copy of the open one', onclick: () => attempt(() => addMap(model?.id ?? 5)) }, 'New…')), list);
  const where = h('span'), under = h('span'), zoomText = h('button.quiet', { title: 'Back to 100 % (1)', style: { width: '56px', justifyContent: 'center' }, onclick: () => stage.zoomTo(1) }, '100 %');
  const stage = new MapCanvas({
    onselect: keys => { tab = keys.length ? 'details' : tab; drawPanel(); },
    onmove: async (changes, label) => (await attempt(async () => { await actions.setMany(model, changes, label); return true; })) ?? false,
    onfollow: id => { location.hash = routes.map(id); },
    oncontext: (e, at, found) => menu(e, contextMenu(at, found)),
    onview: () => {
      zoomText.textContent = `${Math.round(stage.cam.zoom * 100)} %`;
      const p = stage.pointer && stage.toWorld(...stage.pointer).map(Math.round);
      where.textContent = p ? `${p[0]}, ${p[1]}` : '';
      under.textContent = stage.hover && model?.has(stage.hover) ? `${KINDS[parseKey(stage.hover).kind].one}: ${model.label(stage.hover)}` : '';
    },
  }, state);
  const toggle = (label, title, key) => h('button', { title, 'aria-pressed': state[key], class: state[key] ? 'on' : '', onclick: e => { state[key] = !state[key]; e.currentTarget.classList.toggle('on', state[key]); e.currentTarget.setAttribute('aria-pressed', state[key]); remember(); stage.redraw(); } }, label);
  const switches = h('details.mapv-pop', { onkeydown: e => { if (e.key === 'Escape') switches.open = false; } }, h('summary', {}, 'Layers'), h('div', {}, h('b'), h('span.muted', {}, 'Show'), h('span.muted', {}, 'Lock'), LAYERS.map(([id, title]) => [h('span', {}, title),
    h('input', { type: 'checkbox', checked: state.visible.has(id), dataset: { layer: id }, 'aria-label': `Show ${title}`, onchange: e => { state.visible[e.target.checked ? 'add' : 'delete'](id); remember(); stage.redraw(); } }),
    h('input', { type: 'checkbox', checked: state.locked.has(id), 'aria-label': `Lock ${title}`, title: 'Locked things can\'t be selected on the map', onchange: e => { state.locked[e.target.checked ? 'add' : 'delete'](id); remember(); } })])));
  /** Makes sure that what is about to be selected can be seen */
  const showLayers = kinds => { for (const k of kinds) { const { layer } = KINDS[k]; state.visible.add(layer); switches.querySelector(`[data-layer=${layer}]`).checked = true; } stage.redraw(); };
  const closePop = e => { if (!switches.contains(e.target)) switches.open = false; };
  addEventListener('pointerdown', closePop);
  const grid = h('select', { 'aria-label': 'Grid for moving', title: 'Grid for moving. Hold Alt to move freely', onchange: () => { state.snap = +grid.value; remember(); } }, [1, 8, 16, 32].map(n => h('option', { value: n, selected: n === state.snap }, n === 1 ? 'No grid' : `Grid ${n}`)));
  const bar = h('div.bar', {}, h('button', { onclick: e => menu(e, addMenu(stage.center())) }, 'Add…'), switches, toggle('Names', 'Names of NPCs, monsters and destinations', 'names'), toggle('Play', 'Play the animations', 'playing'), grid, h('span.spacer'),
    h('button.quiet', { title: 'Smaller (-)', 'aria-label': 'Zoom out', onclick: () => stage.zoomTo(stage.cam.zoom / 1.25) }, '−'), zoomText, h('button.quiet', { title: 'Larger (+)', 'aria-label': 'Zoom in', onclick: () => stage.zoomTo(stage.cam.zoom * 1.25) }, '+'), h('button', { title: 'Show the whole map (0)', onclick: () => stage.fit() }, 'Whole map'));
  const status = h('div.mapv-status', {}, where, under, h('span.spacer'), h('span', { style: { overflow: 'hidden', textOverflow: 'ellipsis' } }, 'Drag to look around, Shift+drag to select, wheel to zoom, Alt+click for what lies behind'));
  const middle = h('div.mapv-stage', {}, bar, stage.el, status);
  const tabs = h('div.tabs', {}, [['details', 'Details'], ['contents', 'Contents']].map(([k, t]) => h('button', { dataset: { tab: k }, onclick: () => { tab = k; shownKey = ''; drawPanel(); } }, t)));
  const body = h('div.body'), panel = h('div.mapv-panel', {}, tabs, body);
  el.append(h('style', {}, css), h('div.mapv', { onkeydown: keys }, side, middle, panel));

  // ---- loading
  async function loadList() { maps = await get('maps'); drawList(); }
  function drawList() {
    const q = search.value.trim().toLowerCase(), focus = list.contains(document.activeElement) && document.activeElement.dataset.id;
    const shown = maps.filter(m => !q || String(m.id) === q || m.name.toLowerCase().includes(q));
    clear(list, shown.length ? shown.map(m => h('button', { dataset: { id: m.id }, class: m.id === model?.id ? 'on' : '', title: m.problem ?? `${m.name}: ${m.width} x ${m.height}, ${m.npcs} NPCs and monsters, ${m.portals} portals`,
      onclick: () => { if (location.hash === routes.map(m.id)) open([m.id]); else location.hash = routes.map(m.id); },
      oncontextmenu: e => menu(e, [{ label: 'Rename…', key: 'F2', run: () => rename(m.id) }, { label: 'Copy as new map…', disabled: !m.width, run: () => addMap(m.id) }, null, { label: 'Delete…', key: 'Del', danger: true, run: () => removeMap(m.id) }]) },
      h('span.muted.num', {}, String(m.id)), h('span', {}, m.name || h('span.muted', {}, 'no name')), h('small', { class: m.problem ? 'warn' : '' }, m.problem ? '!' : KIND_NAMES[m.kind] ?? ''))) : h('p.empty', {}, 'No map with this name.'));
    if (focus) list.querySelector(`[data-id="${focus}"]`)?.focus({ preventScroll: true });
  }
  /** params: [map id, kind?, index?], the last two select an object */
  async function open([id, kind, index]) {
    const same = model && String(model.id) === String(id ?? lastMap) && !gone, turn = ++loading;
    if (!same || !kind) { if (!same) await load(id ?? lastMap, turn); }
    if (turn !== loading || !model || gone) return;
    const key = kind && keyOf(kind, +index);
    if (key && KINDS[kind] && model.has(key)) { showLayers([kind]); stage.select([key]); stage.reveal(key); }
  }
  async function load(id, turn = ++loading) {
    let data;
    wanted = +id;
    try { data = await get('map', { id }); } catch (e) {
      if (turn !== loading) return;
      gone = true;
      model = null; stage.model = null; stage.ctx.clearRect(0, 0, stage.canvas.width, stage.canvas.height);
      release(body); shownKey = '';
      clear(body, h('p.empty', {}, e.message));
      return drawList();
    }
    if (turn !== loading) return;
    const keep = model?.id === data.id && !gone;
    gone = false;
    model = new MapModel(data);
    lastMap = data.id;
    remember();
    stage.show(model, keep);
    if (pending?.map === model.id) { stage.selected = new Set(pending.keys.filter(k => model.has(k))); tab = 'details'; }
    pending = null;
    if (!keep) { const [p] = model.lists.returnPoints; p ? stage.fit(true, p.x + p.w / 2, p.y + p.h / 2) : stage.fit(true, model.info.width / 2); }
    if (!keep) { drawList(); list.querySelector('.on')?.scrollIntoView({ block: 'nearest' }); }
    drawPanel();
  }
  async function loadTypes() {
    const { rows } = await get('rows', { path: NPCS, cols: 'type' }), types = new Map(rows.map(r => [r.key, r.values.type]));
    const isMonster = await import('../core/npc-panel.js').then(m => m.isMonster).catch(() => t => [0, 1, 10].includes(t));
    stage.renderer.monster = id => isMonster(types.get(id));
    stage.redraw();
  }
  const refreshAll = debounce(() => attempt(async () => { await Promise.all([loadList(), loadTypes(), load(wanted ?? lastMap)]); }), 20);
  const off = on('change', refreshAll);

  // ---- maps
  async function addMap(from) {
    const used = new Set(maps.map(m => m.id)), src = maps.find(m => m.id === from);
    let free = 1;
    while (used.has(free)) free++;
    const id = h('input', { type: 'number', min: 1, max: 998, value: free }), name = h('input', { placeholder: 'New Town', maxLength: 26 });
    const npcs = h('input', { type: 'checkbox', checked: true }), portals = h('input', { type: 'checkbox', checked: true });
    const made = await dialog({ title: 'New map', body: h('div.form', {}, h('p.muted', {}, `Starts as a copy of ${src?.name || `map ${from}`}. To start from another map, open that one first.`),
      h('label.field', {}, h('span', {}, 'Name'), name), h('label.field', {}, h('span', {}, 'Id, 1 to 998'), id), h('label.row', {}, npcs, 'With NPCs and monsters'), h('label.row', {}, portals, 'With portals')),
    buttons: [{ label: 'Cancel', value: null }, { label: 'Add map', primary: true, run: () => post('map/add', { from, id: +id.value, name: name.value, keepNpcs: npcs.checked, keepPortals: portals.checked }) }] });
    if (made) { toast('The map is there. Add a portal to it on another map, so that players can get in.'); location.hash = routes.map(made.id); }
  }
  async function rename(id) {
    const input = h('input', { value: nameOf('map', id), maxLength: 26, style: { width: '100%' } });
    await dialog({ title: `Rename map ${id}`, body: input, buttons: [{ label: 'Cancel', value: null }, { label: 'Rename', primary: true, run: () => post('map/rename', { id, name: input.value }) }] });
  }
  async function removeMap(id) {
    const refs = await usesOf(id);
    const more = refs.length ? ` ${refs.length} ${refs.length === 1 ? 'place still refers' : 'places still refer'} to it, for example ${refs.slice(0, 3).map(refText).join(', ')}.` : '';
    if (!await confirm(`Delete ${nameOf('map', id) || `map ${id}`}?`, `Its files and its name are deleted when you save. The pictures stay.${more}`, 'Delete map')) return;
    if (wanted === id) { // leaves first, so that nothing asks for the deleted files
      const next = maps.find(m => m.id !== id && m.width)?.id;
      if (next) { location.hash = routes.map(next); await load(next); }
    }
    await post('map/delete', { id });
    toast('Map deleted. Undo brings it back.');
  }
  const mapOfPath = p => +(/_(\d+)\.dat$/.exec(p)?.[1] ?? 0);
  const placeText = r => nameOf('map', mapOfPath(r.path)) || `map ${mapOfPath(r.path)}`;
  const refText = r => r.format === 'mapSpawns' ? `Portal in ${placeText(r)}` : r.format === 'mapData' ? `Town of ${placeText(r)}` : `${r.formatTitle}: ${r.label || r.key}`;
  /** Everything outside of the map's own files that refers to it, portals first */
  const usesOf = async id => {
    const rank = r => ['mapSpawns', 'mapData'].indexOf(r.format) + 1 || 3;
    return (await get('refs', { type: 'map', id })).filter(r => mapOfPath(r.path) !== id && r.format !== 'mapNames').sort((a, b) => rank(a) - rank(b));
  };

  // ---- actions
  const selected = () => [...stage.selected];
  async function change(fn, ...args) { const keys = await fn(model, ...args); if (Array.isArray(keys)) await choose(keys); }
  /** Selects new objects once the changed map has arrived */
  async function choose(keys) {
    showLayers(keys.map(k => parseKey(k).kind));
    pending = { map: model.id, keys }; // whichever request is the last one takes them
    await load(model.id);
  }
  const act = {
    copy: () => actions.copy(model, selected()), cut: async () => { await actions.copy(model, selected()); await act.remove('Cut'); }, paste: at => change(actions.paste, at ?? stage.target()), pasteSame: () => change(actions.paste, null),
    duplicate: () => change(actions.duplicate, selected()), 
    async remove(verb = 'Delete') {
      const keys = selected();
      if (keys.length) stage.select([]); // first, so that no form asks for a record which is gone
      try { await actions.remove(model, keys, verb); } catch (e) { stage.select(keys); throw e; }
    },
    all: () => stage.select(stage.inside({ x: -1e6, y: -1e6, w: 2e6, h: 2e6 })),
  };
  const addMenu = at => [
    { label: 'NPC or monster…', run: () => change(actions.ADD.spawn, at) }, { label: 'Portal…', run: () => change(actions.ADD.portal, at) }, { label: 'Return point', run: () => change(actions.ADD.returnPoint, at) }, null,
    ...[['tiles', 'Tile…'], ['tilesFront', 'Object…'], ['animations', 'Animation…'], ['animationsFront', 'Animated object…']].map(([k, label]) => ({ label, run: () => change(actions.ADD.picture, at, k) })),
    { label: 'Background layer…', run: () => change(actions.ADD.background, at) }, null,
    ...[['floor', 'Floor'], ['slopeUp', 'Slope up'], ['slopeDown', 'Slope down'], ['ceiling', 'Ceiling']].map(([k, label]) => ({ label, run: () => change(actions.ADD[k], at) })), null,
    { label: 'Effect', run: () => change(actions.ADD.effect, at) },
  ];
  function contextMenu(at, found) {
    const keys = selected(), kinds = new Set(keys.map(k => parseKey(k).kind)), one = keys.length === 1 && parseKey(keys[0]), o = one && model.get(keys[0]);
    const pictures = keys.length && [...kinds].every(k => KINDS[k].picture), others = found.filter(k => !stage.selected.has(k)).slice(0, 6);
    return [
      ...(one?.kind === 'portals' ? [...o.destinations.filter(Boolean).map(id => ({ label: `Go to ${nameOf('map', id) || `map ${id}`}`, run: () => { location.hash = routes.map(id); } })), null] : []),
      ...(one?.kind === 'spawns' && linkTo('npc', o.npc) ? [{ label: `Open ${nameOf('npc', o.npc)}`, run: () => { location.hash = linkTo('npc', o.npc); } }, null] : []),
      ...(keys.length ? [{ label: 'Copy', key: 'Ctrl+C', run: act.copy }, { label: 'Cut', key: 'Ctrl+X', run: act.cut }] : []),
      { label: 'Paste here', key: 'Ctrl+V', run: () => act.paste(at) }, { label: 'Paste at the same place', key: 'Ctrl+Shift+V', run: act.pasteSame },
      ...(keys.length ? [{ label: 'Duplicate', key: 'Ctrl+D', run: act.duplicate }] : []),
      ...(pictures ? [null, one && { label: KINDS[one.kind].picture === 'tile' ? 'Change picture…' : 'Add frame…', run: () => actions.changePicture(model, keys[0]) },
        { label: 'Bring to front', run: () => change(actions.reorder, keys, true) }, { label: 'Send to back', run: () => change(actions.reorder, keys, false) },
        kinds.size === 1 && { label: /Front$/.test([...kinds][0]) ? 'Keep behind characters' : 'Let it cover characters', run: () => change(actions.switchSide, keys) }] : []),
      ...(others.length ? [null, ...others.map(k => ({ label: `Select ${KINDS[parseKey(k).kind].one.toLowerCase()}: ${model.label(k)}`, run: () => stage.select([k]) }))] : []),
      ...(keys.length ? [null, { label: 'Delete', key: 'Del', danger: true, run: () => act.remove() }] : [null, { label: 'Add…', run: () => menu(e2(at), addMenu(at)) }]),
    ];
  }
  /** Position on the screen of a point of the map, as an event for menu() */
  function e2([x, y]) { const r = stage.canvas.getBoundingClientRect(); return { preventDefault() {}, clientX: r.left + (x - stage.cam.x) * stage.cam.zoom, clientY: r.top + (y - stage.cam.y) * stage.cam.zoom }; }
  function keys(e) {
    if (!model || e.target.closest('input, textarea, select, dialog, .mapv-side, .npc-panel')) return;
    const k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey;
    if (ctrl && k === 'c' && String(getSelection())) return;
    const run = ctrl ? { c: act.copy, x: act.cut, v: e.shiftKey ? act.pasteSame : () => act.paste(), d: act.duplicate, a: act.all }[k] : e.key === 'Delete' ? () => act.remove() : null;
    if (run) { e.preventDefault(); attempt(run); }
  }

  // ---- panel
  function drawPanel() {
    if (!model) return;
    for (const b of tabs.children) b.classList.toggle('on', b.dataset.tab === tab);
    if (tab === 'contents') { shownKey = ''; return drawContents(); }
    const sel = selected();
    // the forms follow changes themselves, so the panel stays until something else is shown
    const key = sel.length === 1 ? `${model.id}:${sel[0]}:${sel[0].startsWith('spawns') ? model.get(sel[0]).npc : ''}` : sel.length ? `${sel.length}:${sel.join()}` : `map:${model.id}:${model.name}:${!!model.paths.intro}`;
    if (key === shownKey) return body.querySelector('.follow')?.redraw?.();
    shownKey = key;
    release(body);
    body.scrollTop = 0;
    clear(body, sel.length === 1 ? objectPanel(sel[0]) : sel.length ? manyPanel(sel) : mapPanel());
  }
  const button = (label, run, props) => h('button', { ...props, onclick: () => attempt(run) }, label);
  const objectActions = () => h('div.row', {}, button('Copy', act.copy, { title: 'Ctrl+C' }), button('Duplicate', act.duplicate, { title: 'Ctrl+D' }), button('Show', () => stage.reveal(selected()[0]), { title: 'Move the view there' }), button('Delete', () => act.remove(), { class: 'danger', title: 'Del' }));

  function objectPanel(key) {
    const { kind, index } = parseKey(key), o = model.get(key), k = KINDS[kind], out = h('div.col', { style: { gap: '12px' } });
    out.append(h('div', {}, h('div.muted', {}, k.one), h('h3', {}, model.label(key))), objectActions());
    if (kind === 'portals') {
      const links = h('div.col.follow');
      links.redraw = () => clear(links, model.has(key) ? model.get(key).destinations.filter(Boolean).map(id => h('a.button', { href: routes.map(id) }, `Go to ${nameOf('map', id) || `map ${id}`}`)) : []);
      links.redraw();
      out.append(links);
    }
    if (k.picture) {
      const crop = h('canvas.crop.checker.pixel.follow');
      crop.redraw = () => model.has(key) && drawCrop(crop, model.get(key), k.picture === 'tile');
      out.append(crop, h('div.row', {}, button(k.picture === 'tile' ? 'Change picture…' : 'Add frame…', () => actions.changePicture(model, key)), button('To front', () => change(actions.reorder, selected(), true), { title: 'Covers the others of its kind' }), button('To back', () => change(actions.reorder, selected(), false))));
      requestAnimationFrame(crop.redraw);
    }
    out.append(recordForm({ path: model.path(kind), table: kind, index }));
    if (kind === 'spawns') {
      const box = h('div', { style: { borderTop: '1px solid var(--line)', margin: '0 -12px' } });
      out.append(box);
      npcDetails(o.npc).then(p => box.isConnected || out.isConnected ? box.append(p) : p.dispose?.());
    }
    return out;
  }
  async function drawCrop(canvas, o, tile) {
    const src = tile ? o : o.frames[0];
    if (!src || o.w <= 0 || o.h <= 0) return;
    const b = await createImageBitmap(await (await fetch(picUrl(picturePath(src.picture, isTransparent(tile ? o.format : o.type))))).blob()).catch(() => null), r = devicePixelRatio || 1;
    canvas.width = canvas.clientWidth * r; canvas.height = canvas.clientHeight * r;
    if (!b || !canvas.width) return;
    const s = Math.min(canvas.width / o.w, canvas.height / o.h, 2 * r), ctx = canvas.getContext('2d');
    ctx.imageSmoothingEnabled = s < 1;
    ctx.drawImage(b, src.srcX, src.srcY, o.w, o.h, (canvas.width - o.w * s) / 2, (canvas.height - o.h * s) / 2, o.w * s, o.h * s);
  }
  function manyPanel(sel) {
    const kinds = new Map();
    for (const k of sel) { const { kind } = parseKey(k); kinds.set(kind, (kinds.get(kind) ?? 0) + 1); }
    const dx = h('input', { type: 'number', value: 0, 'aria-label': 'Right' }), dy = h('input', { type: 'number', value: 0, 'aria-label': 'Down' });
    return h('div.col', { style: { gap: '12px' } }, h('h3', {}, `${sel.length} objects selected`), h('div.row', {}, [...kinds].map(([k, n]) => h('button.quiet', { title: 'Keep only these selected', onclick: () => stage.select(sel.filter(x => parseKey(x).kind === k)) }, `${n} ${KINDS[k][n === 1 ? 'one' : 'many'].toLowerCase()}`))), objectActions(),
      h('div.form', {}, h('div.fields', {}, h('label.field', {}, h('span', {}, 'Move right by'), dx), h('label.field', {}, h('span', {}, 'Move down by'), dy))),
      h('div', {}, button('Move', () => actions.setMany(model, sel.filter(k => parseKey(k).kind !== 'backgrounds').map(key => { const o = model.get(key); return { key, values: { x: o.x + +dx.value, y: o.y + +dy.value } }; }), `Move ${sel.length} objects`))));
  }
  function mapPanel() {
    const out = h('div.col', { style: { gap: '14px' } }), more = (title, fill) => {
      const box = h('div.col'), d = h('details.more', { ontoggle: () => { if (d.open && !box.childElementCount) attempt(async () => clear(box, await fill())); } }, h('summary', {}, title), box);
      return d;
    };
    out.append(h('div', {}, h('div.muted', {}, `Map ${model.id}`), h('h3', {}, model.name || 'No name')),
      h('div.row', {}, button('Rename…', () => rename(model.id)), button('Copy as new map…', () => addMap(model.id)), button('Delete…', () => removeMap(model.id), { class: 'danger' })),
      recordForm({ path: model.paths.data, table: 'map', index: 0, skip: ['id'] }),
      h('div', {}, h('h4', {}, 'Music'), model.music.length ? model.music.map(m => h('div.col', { style: { gap: '4px', margin: '6px 0' } }, h('span', {}, m), h('audio', { controls: true, preload: 'none', src: `/api/raw?path=${encodeURIComponent(m)}`, style: { width: '100%', height: '32px' } }))) : h('p', {}, 'None'),
        h('p.muted', {}, `${model.music.length > 1 ? 'The game picks one of them by chance. ' : ''}Which music a map has is fixed inside the game program. You can replace the sound file, which changes every map that uses it.`)),
      model.paths.intro ? h('div', {}, h('h4', { style: { marginBottom: '6px' } }, 'Text shown when entering'), recordForm({ path: model.paths.intro, table: 'text', index: 0, skip: ['map'] }), h('div', { style: { marginTop: '8px' } }, button('Remove text', () => post('file', { op: 'delete', paths: [model.paths.intro] }), { class: 'danger' })))
        : h('div', {}, button('Add a text shown when entering', () => actions.addIntro(model.id))),
      more('Where this map is used', async () => {
        const refs = await usesOf(model.id);
        return refs.length ? refs.map(r => r.format === 'mapSpawns' || r.format === 'mapData' ? h('a', { href: routes.map(mapOfPath(r.path)) + (r.format === 'mapSpawns' ? `/${r.table}/${r.index}` : '') }, refText(r)) : h('span', {}, refText(r))) : h('p.muted', {}, 'Nothing leads to this map.');
      }));
    return out;
  }
  function drawContents() {
    release(body);
    const top = body.scrollTop, rows = model.lists[contents];
    clear(body, h('select', { 'aria-label': 'Kind', style: { width: '100%', marginBottom: '8px' }, onchange: e => { contents = e.target.value; body.scrollTop = 0; drawContents(); } }, Object.entries(KINDS).map(([k, v]) => h('option', { value: k, selected: k === contents }, `${v.many} (${model.lists[k].length}${model.limits[k] ? ` of ${model.limits[k]}` : ''})`))),
      h('div.mapv-items', { onkeydown: e => { const b = document.activeElement; if (e.key === 'ArrowDown') { e.preventDefault(); b.nextElementSibling?.focus(); } if (e.key === 'ArrowUp') { e.preventDefault(); b.previousElementSibling?.focus(); } } }, rows.map((o, i) => {
        const key = keyOf(contents, i);
        return h('button', { class: stage.selected.has(key) ? 'on' : '', onclick: e => {
          const next = e.ctrlKey ? new Set(stage.selected) : new Set();
          next.has(key) ? next.delete(key) : next.add(key);
          stage.select(next, true);
          for (const [n, b] of [...e.currentTarget.parentElement.children].entries()) b.classList.toggle('on', next.has(keyOf(contents, n)));
          showLayers([contents]);
          if (!e.ctrlKey) stage.reveal(key);
        }, ondblclick: () => { tab = 'details'; drawPanel(); }, oncontextmenu: e => { if (!stage.selected.has(key)) stage.select([key], true); menu(e, [{ label: 'Details', run: () => { tab = 'details'; drawPanel(); } }, ...contextMenu(stage.center(), [])]); } },
        contents === 'spawns' ? spriteThumb('npc', o.npc, 28) : h('span.muted.num', {}, String(i + 1)), h('span', {}, model.label(key)), h('span.muted.num', {}, o.x !== undefined ? `${o.x}, ${o.y}` : ''));
      })), rows.length ? null : h('p.muted', {}, 'None on this map.'));
    body.scrollTop = top;
  }

  await Promise.all([loadList(), attempt(loadTypes), open(params)]);
  drawList();
  list.querySelector('.on')?.scrollIntoView({ block: 'center' });
  return { update: open, dispose() { off(); stage.dispose(); removeEventListener('pointerdown', closePop); } };
}

export default { id: 'maps', title: 'Maps', order: 10, mount };
