// Choosing a part of a map picture, for tiles, objects and animations.
import { get, picUrl } from './api.js';
import { clear, dialog, h } from './ui.js';
import { loadPicture } from './sprite.js';
import { picturePath } from './map-render.js';

/**
 * choosePicture({ picture, transparent, rect: { x, y, w, h }, used }) -> { picture, transparent, x, y, w, h } or null.
 * used(picture, transparent) -> rectangles that are already in use, a click takes one of them.
 */
export async function choosePicture({ title = 'Choose from a picture', picture = 1, transparent = true, rect, used = () => [], fixedKind = false, label = 'Use this part' }) {
  const all = await get('map/pictures');
  let current = { picture, transparent }, sel = rect && rect.w > 0 ? { ...rect } : null, bitmap = null, zoom = 1, drag = null, hint = null;
  const canvas = h('canvas.pixel.checker', { style: { display: 'block', cursor: 'crosshair', touchAction: 'none' } }), ctx = canvas.getContext('2d');
  const strip = h('div', { style: { overflow: 'auto', display: 'grid', gridTemplateColumns: '1fr 1fr', gridAutoRows: '90px', gap: '4px', alignContent: 'start', minHeight: 0 } });
  const kind = h('select', { disabled: fixedKind, 'aria-label': 'Kind of picture', onchange: () => { current.transparent = kind.value === '1'; sel = null; list(); show((current.transparent ? all.transparent : all.opaque)[0]); } },
    h('option', { value: '1', selected: transparent }, 'Soft edges (_8b)'), h('option', { value: '0', selected: !transparent }, 'Hard edges (_1b)'));
  const grid = h('select', { 'aria-label': 'Grid' }, [1, 8, 16, 32, 64].map(n => h('option', { value: n, selected: n === 1 }, n === 1 ? 'No grid' : `Grid ${n}`)));
  const inputs = Object.fromEntries([['x', 'X'], ['y', 'Y'], ['w', 'Width'], ['h', 'Height']].map(([k, t]) => [k, h('input', { type: 'number', min: 0, 'aria-label': t, title: t, style: { width: '72px' }, onchange: () => { sel = { x: 0, y: 0, w: 1, h: 1, ...sel, [k]: Math.max(k === 'w' || k === 'h' ? 1 : 0, +inputs[k].value) }; draw(); } })]));
  const name = h('span.muted');

  function list() {
    clear(strip, (current.transparent ? all.transparent : all.opaque).map(n => h('button.quiet', { type: 'button', dataset: { n }, style: { flexDirection: 'column', padding: '3px', gap: 0 }, onclick: () => { sel = null; show(n); } },
      h('img.checker', { src: picUrl(picturePath(n, current.transparent), { max: 64 }), loading: 'lazy', alt: '', style: { width: '64px', height: '64px', objectFit: 'contain' } }), h('span.muted', {}, String(n)))));
  }
  async function show(n) {
    if (n === undefined) return;
    current.picture = n;
    for (const b of strip.children) b.classList.toggle('on', +b.dataset.n === n);
    strip.querySelector('.on')?.scrollIntoView({ block: 'nearest' });
    const b = await loadPicture(picturePath(n, current.transparent));
    if (current.picture !== n) return;
    bitmap = b;
    name.textContent = b ? `${b.width} x ${b.height}` : 'This picture doesn\'t exist';
    draw();
  }
  function draw() {
    for (const k of 'xywh') inputs[k].value = sel ? sel[k] : '';
    if (!bitmap) { canvas.width = canvas.height = 1; return; }
    const r = devicePixelRatio || 1, side = 512;
    zoom = side / Math.max(bitmap.width, bitmap.height);
    canvas.width = bitmap.width * zoom * r; canvas.height = bitmap.height * zoom * r;
    canvas.style.width = `${bitmap.width * zoom}px`; canvas.style.height = `${bitmap.height * zoom}px`;
    ctx.scale(zoom * r, zoom * r);
    ctx.imageSmoothingEnabled = zoom < 1;
    ctx.drawImage(bitmap, 0, 0);
    ctx.lineWidth = 1 / zoom;
    ctx.strokeStyle = '#66b3ff90';
    for (const u of used(current.picture, current.transparent)) ctx.strokeRect(u.x, u.y, u.w, u.h);
    if (hint && !drag) { ctx.fillStyle = '#66b3ff40'; ctx.fillRect(hint.x, hint.y, hint.w, hint.h); }
    if (sel) { ctx.lineWidth = 4 / zoom; ctx.strokeStyle = '#000a'; ctx.strokeRect(sel.x, sel.y, sel.w, sel.h); ctx.lineWidth = 2 / zoom; ctx.strokeStyle = '#ff5ec4'; ctx.strokeRect(sel.x, sel.y, sel.w, sel.h); }
  }
  const at = e => { const b = canvas.getBoundingClientRect(); return [(e.clientX - b.left) / zoom, (e.clientY - b.top) / zoom]; };
  /** Smallest used part under the pointer */
  const usedAt = ([x, y]) => used(current.picture, current.transparent).filter(u => x >= u.x && y >= u.y && x < u.x + u.w && y < u.y + u.h).sort((a, b) => a.w * a.h - b.w * b.h)[0] ?? null;
  canvas.addEventListener('pointerdown', e => { if (!bitmap || e.button) return; canvas.setPointerCapture(e.pointerId); drag = { from: at(e), moved: false }; });
  canvas.addEventListener('pointermove', e => {
    if (!bitmap) return;
    const p = at(e);
    if (!drag) { const u = usedAt(p); if (u?.x !== hint?.x || u?.y !== hint?.y || u?.w !== hint?.w) { hint = u; draw(); } return; }
    if (!drag.moved && Math.hypot(p[0] - drag.from[0], p[1] - drag.from[1]) * zoom < 4) return;
    drag.moved = true;
    const g = +grid.value, lim = [bitmap.width, bitmap.height], a = [], b = [];
    for (const i of [0, 1]) {
      a[i] = Math.max(0, Math.floor(Math.min(drag.from[i], p[i]) / g) * g);
      b[i] = Math.min(lim[i], Math.ceil(Math.max(drag.from[i], p[i]) / g) * g);
    }
    sel = { x: a[0], y: a[1], w: Math.max(1, b[0] - a[0]), h: Math.max(1, b[1] - a[1]) };
    draw();
  });
  canvas.addEventListener('pointerup', e => { if (drag && !drag.moved) { const u = usedAt(at(e)); if (u) sel = { x: u.x, y: u.y, w: u.w, h: u.h }; } drag = null; draw(); });

  list();
  const done = dialog({
    title, width: 760, body: h('div.col', {}, h('div.row', {}, kind, grid, Object.values(inputs), name),
      h('p.muted', {}, 'Drag a rectangle, or click one of the outlined parts, which this map already uses.'),
      h('div', { style: { display: 'grid', gridTemplateColumns: '170px minmax(0, 1fr)', gap: '10px', height: 'min(520px, 56vh)' } }, strip, h('div', { style: { overflow: 'auto', minHeight: 0 } }, canvas))),
    buttons: [{ label: 'Cancel', value: null }, { label, primary: true, run: () => {
      if (!sel) throw new Error('Drag a rectangle on the picture first');
      if (!bitmap || sel.x + sel.w > bitmap.width || sel.y + sel.h > bitmap.height) throw new Error('The rectangle is outside of the picture');
      return { ...current, ...sel };
    } }],
  });
  show(picture);
  return done;
}
