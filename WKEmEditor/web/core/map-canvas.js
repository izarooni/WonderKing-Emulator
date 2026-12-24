// The map on the screen: moving around, choosing, dragging and resizing.
import { h } from './ui.js';
import { KINDS, keyOf, parseKey } from './map-model.js';
import { MapRenderer } from './map-render.js';

const MIN_ZOOM = 0.05, MAX_ZOOM = 8;
const HANDLES = [[0, 0], [0.5, 0], [1, 0], [1, 0.5], [1, 1], [0.5, 1], [0, 1], [0, 0.5]];
const CURSORS = ['nwse', 'ns', 'nesw', 'ew', 'nwse', 'ns', 'nesw', 'ew'];
/** What of an object a move changes; a background layer consists of parts */
const placeOf = (kind, o) => kind === 'backgrounds' ? { parts: o.parts }
  : { x: o.x, y: o.y, w: o.w, h: o.h, ...(o.srcX !== undefined && { srcX: o.srcX, srcY: o.srcY }) };

/**
 * o: onselect(keys), onmove([{ key, values }], label) -> promise, onfollow(mapId), oncontext(event, point, keys), onview()
 * state: { visible: Set, locked: Set, names, playing, snap }, shared with the view, call redraw() after changing it
 */
export class MapCanvas {
  constructor(o, state) {
    this.o = o;
    this.state = state;
    this.cam = { x: 0, y: 0, zoom: 1 };
    this.selected = new Set();
    this.model = null;
    this.canvas = h('canvas', { tabIndex: 0, 'aria-label': 'Map', style: { position: 'absolute', inset: 0, width: '100%', height: '100%', touchAction: 'none', outlineOffset: '-2px' } });
    this.el = h('div', { style: { position: 'relative', overflow: 'hidden', height: '100%', minHeight: 0 } }, this.canvas);
    this.ctx = this.canvas.getContext('2d');
    this.renderer = new MapRenderer(() => this.redraw());
    this.resize = new ResizeObserver(() => { this.redraw(); if (this.wantFit && this.el.clientWidth && this.model) this.fit(this.wantFit.fill, this.wantFit.x, this.wantFit.y); });
    this.resize.observe(this.el);
    const on = (t, f, opt) => this.canvas.addEventListener(t, f.bind(this), opt);
    on('pointerdown', this.down); on('pointermove', this.move); on('pointerup', this.up); on('pointercancel', this.cancel);
    on('wheel', this.wheel, { passive: false }); on('dblclick', this.double); on('contextmenu', this.context);
    on('pointerleave', () => { this.pointer = null; if (this.hover) { this.hover = null; this.redraw(); } });
    on('keydown', this.key); on('keyup', this.keyup);
    this.loop = this.loop.bind(this);
    this.dirty = true;
    this.frame = requestAnimationFrame(this.loop);
  }
  dispose() { cancelAnimationFrame(this.frame); this.resize.disconnect(); this.renderer.dispose(); }
  redraw() { this.dirty = true; }
  loop(time) {
    this.frame = requestAnimationFrame(this.loop);
    if (!this.dirty && !this.state.playing || !this.model || !this.el.clientWidth) return;
    this.dirty = false;
    if (this.state.playing) this.time = time;
    const ratio = devicePixelRatio || 1, w = this.el.clientWidth, hh = this.el.clientHeight, W = Math.round(w * ratio), H = Math.round(hh * ratio);
    if (this.canvas.width !== W || this.canvas.height !== H) { this.canvas.width = W; this.canvas.height = H; }
    this.renderer.draw(this.ctx, this.model, {
      cam: this.cam, w, h: hh, ratio, time: this.time ?? 0, visible: this.state.visible, names: this.state.names,
      selected: this.selected, hover: this.drag ? null : this.hover, handles: this.handles(), marquee: this.drag?.mode === 'marquee' ? this.drag.rect : null,
    });
  }

  // ---- content and camera
  /** keep: the same map after a change */
  show(model, keep = false) {
    if (this.drag && this.drag.mode !== 'pan') this.drag = null; // it changed the old objects
    this.model = model;
    if (!keep) { this.selected.clear(); this.hover = null; }
    else for (const k of this.selected) if (!model.has(k)) this.selected.delete(k);
    this.redraw();
  }
  size() { return { w: this.el.clientWidth || 800, h: this.el.clientHeight || 600 }; }
  toWorld(x, y) { return [this.cam.x + x / this.cam.zoom, this.cam.y + y / this.cam.zoom]; }
  clamp() {
    const { w, h: hh } = this.size(), { width, height } = this.model.info;
    const axis = (pos, view, map) => view >= map ? (map - view) / 2 : Math.max(-view * 0.3, Math.min(pos, map - view * 0.7));
    this.cam.x = axis(this.cam.x, w / this.cam.zoom, width);
    this.cam.y = axis(this.cam.y, hh / this.cam.zoom, height);
    this.redraw();
    this.o.onview?.();
  }
  zoomTo(zoom, px, py) {
    const { w, h: hh } = this.size(), x = px ?? w / 2, y = py ?? hh / 2, [wx, wy] = this.toWorld(x, y);
    this.cam.zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom));
    this.cam.x = wx - x / this.cam.zoom;
    this.cam.y = wy - y / this.cam.zoom;
    this.clamp();
  }
  /** Shows the whole map, or with fill as much as fills the screen, around x and y */
  fit(fill = false, x = 0, y = Infinity) {
    this.wantFit = !this.el.clientWidth && { fill, x, y };
    const { w, h: hh } = this.size(), { width, height } = this.model.info, a = w / (width || 1), b = hh / (height || 1);
    this.cam.zoom = Math.max(MIN_ZOOM, Math.min(1, fill ? Math.max(a, b) : Math.min(a, b)));
    const view = [w / this.cam.zoom, hh / this.cam.zoom];
    this.cam.x = Math.max(0, Math.min(width - view[0], x - view[0] / 2));
    this.cam.y = Math.max(0, Math.min(height - view[1], y - view[1] / 2));
    this.clamp();
  }
  centerOn(x, y, zoom = this.cam.zoom) {
    const { w, h: hh } = this.size();
    this.cam.zoom = zoom;
    this.cam.x = x - w / 2 / zoom;
    this.cam.y = y - hh / 2 / zoom;
    this.clamp();
  }
  reveal(key) {
    // a background layer moves with the camera, so there is no place to go to
    if (parseKey(key).kind === 'backgrounds') return;
    const r = this.renderer.worldRect(this.model, key);
    this.centerOn(r.x + r.w / 2, r.y + r.h / 2, Math.max(0.6, this.cam.zoom));
  }
  center() { const { w, h: hh } = this.size(); return this.toWorld(w / 2, hh / 2).map(Math.round); }
  /** Where to paste: at the pointer, or in the middle if it is somewhere else */
  target() { return this.pointer ? this.toWorld(...this.pointer).map(Math.round) : this.center(); }

  select(keys, quiet = false) {
    this.selected = new Set(keys);
    this.redraw();
    if (!quiet) this.o.onselect([...this.selected]);
  }

  // ---- pointer
  at(e) { const r = this.canvas.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; }
  find(px, py) { return this.renderer.at(this.model, ...this.toWorld(px, py), { ...this.state, zoom: this.cam.zoom }); }
  linkAt(px, py) { return this.renderer.links.find(l => px >= l.x && px <= l.x + l.w && py >= l.y && py <= l.y + l.h); }
  handles() {
    if (this.selected.size !== 1 || !this.model) return null;
    const [key] = this.selected;
    if (!this.model.has(key) || parseKey(key).kind === 'backgrounds' || !this.state.visible.has(KINDS[parseKey(key).kind].layer)) return null;
    const r = this.renderer.worldRect(this.model, key), z = this.cam.zoom;
    if (r.w * z < 14 && r.h * z < 14) return null;
    return HANDLES.map(([a, b]) => [(r.x + r.w * a - this.cam.x) * z, (r.y + r.h * b - this.cam.y) * z]);
  }
  handleAt(px, py) { return this.handles()?.findIndex(([x, y]) => Math.abs(px - x) <= 7 && Math.abs(py - y) <= 7) ?? -1; }

  down(e) {
    if (!this.model) return;
    this.canvas.focus({ preventScroll: true });
    const [px, py] = this.at(e);
    this.pointer = [px, py];
    if (e.button === 2) return;
    this.canvas.setPointerCapture(e.pointerId);
    const base = { px, py, cam: { ...this.cam }, moved: false, event: e }, handle = e.button === 0 ? this.handleAt(px, py) : -1;
    const found = e.button === 0 && handle < 0 ? this.find(px, py) : [];
    if (e.button === 1 || this.space) this.drag = { ...base, mode: 'pan', middle: true };
    else if (handle >= 0) this.drag = { ...base, mode: 'resize', handle, items: this.grab() };
    else if (e.shiftKey) this.drag = { ...base, mode: 'marquee', found, rect: { x: 0, y: 0, w: 0, h: 0 } };
    else if (!e.ctrlKey && !e.altKey && found.some(k => this.selected.has(k))) this.drag = { ...base, mode: 'move', items: this.grab(), found };
    else this.drag = { ...base, mode: 'pan', found, link: this.linkAt(px, py) };
    if (e.button === 1) e.preventDefault();
  }
  grab() { return [...this.selected].filter(k => this.model.has(k)).map(key => ({ key, old: structuredClone(placeOf(parseKey(key).kind, this.model.get(key))), scale: this.scaleOf(key) })); }
  scaleOf(key) { const l = this.model.layerOf(key); return l >= 0 ? this.renderer.places?.[l]?.scale ?? 1 : 1; }
  move(e) {
    if (!this.model) return;
    const [px, py] = this.at(e), d = this.drag;
    this.pointer = [px, py];
    if (!d) {
      const handle = this.handleAt(px, py), link = handle < 0 && this.linkAt(px, py), found = handle < 0 && !link ? this.find(px, py) : [], hover = found[0] ?? null;
      this.canvas.style.cursor = handle >= 0 ? `${CURSORS[handle]}-resize` : link ? 'pointer' : found.some(k => this.selected.has(k)) ? 'move' : hover ? 'default' : 'grab';
      if (hover !== this.hover) { this.hover = hover; this.redraw(); }
      this.o.onview?.();
      return;
    }
    if (!d.moved && Math.hypot(px - d.px, py - d.py) < 4) return;
    d.moved = true;
    const dx = (px - d.px) / this.cam.zoom, dy = (py - d.py) / this.cam.zoom;
    if (d.mode === 'pan') { this.canvas.style.cursor = 'grabbing'; this.cam.x = d.cam.x - dx; this.cam.y = d.cam.y - dy; this.clamp(); }
    else if (d.mode === 'marquee') {
      const [ax, ay] = this.toWorld(d.px, d.py), [bx, by] = this.toWorld(px, py);
      d.rect = { x: Math.min(ax, bx), y: Math.min(ay, by), w: Math.abs(ax - bx), h: Math.abs(ay - by) };
    } else if (d.mode === 'move') this.shift(d.items, dx, dy, e.altKey);
    else if (d.mode === 'resize') this.stretch(d, dx, dy, e.altKey);
    this.redraw();
  }
  snapped(v, free) { const s = this.state.snap; return s > 1 && !free ? Math.round(v / s) * s : Math.round(v); }
  shift(items, dx, dy, free) {
    // the first object snaps, the others keep their distance to it
    const first = items[0], a = first.old.parts?.[0] ?? first.old;
    const mx = this.snapped(a.x + dx / first.scale, free) - a.x, my = this.snapped(a.y + dy / first.scale, free) - a.y;
    for (const { key, old } of items) {
      const o = this.model.get(key);
      if (old.parts) o.parts = old.parts.map(p => ({ ...p, x: p.x + mx, y: p.y + my }));
      else { o.x = old.x + mx; o.y = old.y + my; }
    }
    this.model.arrangeSpawns();
  }
  stretch({ handle, items: [{ key, old, scale }] }, dx, dy, free) {
    const [a, b] = HANDLES[handle], o = this.model.get(key);
    const axis = (side, pos, len, by, src = Infinity) => {
      if (side === 0.5) return [pos, len];
      if (side === 1) return [pos, Math.max(1, this.snapped(pos + len + by, free) - pos)];
      const start = Math.max(pos - src, Math.min(pos + len - 1, this.snapped(pos + by, free)));
      return [start, pos + len - start];
    };
    [o.x, o.w] = axis(a, old.x, old.w, dx / scale, old.srcX);
    [o.y, o.h] = axis(b, old.y, old.h, dy / scale, old.srcY);
    // the picture of a tile stays where it is when the left or upper edge moves
    if (old.srcX !== undefined) { o.srcX = old.srcX + o.x - old.x; o.srcY = old.srcY + o.y - old.y; }
    this.model.arrangeSpawns();
  }
  up(e) {
    const d = this.drag;
    this.drag = null;
    this.redraw();
    if (!d || !this.model) return;
    this.canvas.style.cursor = '';
    if (d.mode === 'marquee' && d.moved) return this.select([...(e.ctrlKey ? this.selected : []), ...this.inside(d.rect)]);
    if (d.moved && (d.mode === 'move' || d.mode === 'resize')) return this.commit(d.items, d.mode === 'move' ? 'Move' : 'Resize');
    if (d.moved || d.middle || d.mode === 'resize') return;
    if (d.link && !e.ctrlKey && !e.shiftKey) return this.o.onfollow(d.link.map);
    const found = d.found ?? [], top = found[0];
    if (e.altKey && found.length) { // one deeper with every click
      const i = found.findIndex(k => this.selected.has(k));
      return this.select([found[(i + 1) % found.length]]);
    }
    if (e.shiftKey || e.ctrlKey) {
      if (!top) return;
      const next = new Set(this.selected);
      next.has(top) ? next.delete(top) : next.add(top);
      return this.select(next);
    }
    if (d.mode === 'move' && this.selected.size === 1) return;
    this.select(top ? [top] : []);
  }
  cancel() {
    const d = this.drag;
    this.drag = null;
    if (d?.items && this.model) { this.restore(d.items); }
    this.redraw();
  }
  restore(items) { for (const { key, old } of items) if (this.model.has(key)) Object.assign(this.model.get(key), old); this.model.arrangeSpawns(); this.redraw(); }
  /** Objects which are completely inside a rectangle */
  inside(r) {
    const out = [];
    for (const [kind, k] of Object.entries(KINDS)) {
      if (kind === 'backgrounds' || !this.state.visible.has(k.layer) || this.state.locked.has(k.layer)) continue;
      this.model.lists[kind].forEach((_, i) => {
        const key = keyOf(kind, i), a = kind === 'spawns' ? this.renderer.spriteRect(this.model.get(key)) : this.renderer.worldRect(this.model, key);
        if (a.x >= r.x && a.y >= r.y && a.x + a.w <= r.x + r.w && a.y + a.h <= r.y + r.h) out.push(key);
      });
    }
    return out;
  }
  async commit(items, verb) {
    const changes = [];
    for (const { key, old } of items) {
      const now = placeOf(parseKey(key).kind, this.model.get(key)), values = {};
      for (const k of Object.keys(old)) if (JSON.stringify(old[k]) !== JSON.stringify(now[k])) values[k] = now[k];
      if (Object.keys(values).length) changes.push({ key, values });
    }
    if (!changes.length) return;
    const n = changes.length, label = `${verb} ${n === 1 ? this.model.label(changes[0].key) : `${n} objects`}`;
    if (!await this.o.onmove(changes, label)) this.restore(items);
  }
  double(e) {
    const [px, py] = this.at(e), key = this.find(px, py).find(k => parseKey(k).kind === 'portals');
    const to = key && this.model.get(key).destinations.find(Boolean);
    if (to) this.o.onfollow(to);
  }
  context(e) {
    if (!this.model) return;
    e.preventDefault();
    const [px, py] = this.at(e), found = this.find(px, py);
    this.pointer = [px, py];
    if (!found.some(k => this.selected.has(k))) this.select(found.slice(0, 1));
    this.o.oncontext(e, this.toWorld(px, py).map(Math.round), found);
  }
  wheel(e) {
    if (!this.model) return;
    e.preventDefault();
    if (e.shiftKey) { this.cam.x += (e.deltaY || e.deltaX) / this.cam.zoom; return this.clamp(); }
    const lines = e.deltaMode === 1 ? e.deltaY * 33 : e.deltaY;
    this.zoomTo(this.cam.zoom * Math.exp(-lines * 0.0015), ...this.at(e));
  }

  // ---- keyboard: arrows move the selection, or the view if nothing is selected
  key(e) {
    if (!this.model) return;
    const arrow = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[e.key];
    if (e.key === ' ') { this.space = true; this.canvas.style.cursor = 'grab'; return e.preventDefault(); }
    if (e.key === 'Escape') {
      if (this.drag || this.nudge) { this.cancel(); if (this.nudge) this.restore(this.nudge.items); this.nudge = null; } else if (this.selected.size) this.select([]);
      return;
    }
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    if (arrow) {
      e.preventDefault();
      if (!this.selected.size) { this.cam.x += arrow[0] * 80 / this.cam.zoom; this.cam.y += arrow[1] * 80 / this.cam.zoom; return this.clamp(); }
      const step = e.shiftKey ? 10 : 1;
      this.nudge ??= { items: this.grab(), x: 0, y: 0 };
      this.nudge.x += arrow[0] * step;
      this.nudge.y += arrow[1] * step;
      this.shift(this.nudge.items.map(i => ({ ...i, scale: 1 })), this.nudge.x, this.nudge.y, true);
      return this.redraw();
    }
    if (e.key === '+' || e.key === '=') this.zoomTo(this.cam.zoom * 1.25);
    else if (e.key === '-') this.zoomTo(this.cam.zoom / 1.25);
    else if (e.key === '0') this.fit();
    else if (e.key === '1') this.zoomTo(1);
  }
  keyup(e) {
    if (e.key === ' ') { this.space = false; this.canvas.style.cursor = ''; }
    if (e.key.startsWith('Arrow') && this.nudge) { const { items } = this.nudge; this.nudge = null; this.commit(items, 'Move'); }
  }
}
