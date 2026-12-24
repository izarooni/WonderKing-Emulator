// Draws a map the way the client does [00457620, 00445A60]: each background layer with its animations, tiles, animations, and
// then objects and characters sorted by their lower edge. On top the things the game doesn't show: areas, ground, names.
import { get, isDirty, nameOf, on } from './api.js';
import { drawFrame, getSprite, loadPicture, loadSprite } from './sprite.js';
import { KINDS, MAP_LAYER, keyOf, parseKey } from './map-model.js';

const TICK = 1000 / 60;
export const picturePath = (n, transparent) => `picdata/mappic_${n}_${transparent ? 8 : 1}b.dat`;
export const isTransparent = kind => kind === 1 || kind === 5; // types of animations; tiles have 1 too
const COLORS = { monster: '#ff7a66', npc: '#5fe09a', portals: '#66b3ff', returnPoints: '#ffd84d', effects: '#cda2ff', footholds: '#ff5ec4', other: '#ffffff' };

export class MapRenderer {
  /** changed() is called when a picture has arrived and the map should be drawn again */
  constructor(changed) {
    this.changed = changed;
    this.pictures = new Map(); // path -> { bitmap }
    this.sprites = new Map();  // npc id -> { sprite, bitmap }
    this.monster = () => false;
    this.links = [];           // clickable names of portals: { x, y, w, h, map } on the screen
    this.known = null;         // which pictures exist: { opaque: Set, transparent: Set }
    this.findPictures();
    this.off = on('change', () => {
      this.findPictures();
      for (const [path, p] of this.pictures) if (p.dirty || !p.bitmap || isDirty(path)) this.load(path, p); // the old one stays until the new one is there
      for (const [id, s] of this.sprites) this.loadSprite(id, s);
    });
  }
  dispose() { this.off(); }
  async findPictures() {
    const r = await get('map/pictures').catch(() => null);
    if (r) this.known = { opaque: new Set(r.opaque), transparent: new Set(r.transparent) };
    this.changed();
  }

  load(path, entry) {
    entry.dirty = isDirty(path);
    loadPicture(path).then(b => { entry.bitmap = b; this.changed(); });
  }
  /** ImageBitmap, or null while it loads or if there is no such picture. Some original tiles name picture 0, which doesn't exist */
  picture(n, transparent) {
    if (!this.known?.[transparent ? 'transparent' : 'opaque'].has(n)) return null;
    const path = picturePath(n, transparent);
    let p = this.pictures.get(path);
    if (!p) { this.pictures.set(path, p = { bitmap: null }); this.load(path, p); }
    return p.bitmap;
  }
  loadSprite(id, entry) {
    getSprite('npc', id).then(async sprite => {
      const bitmap = sprite && await loadSprite(sprite);
      Object.assign(entry, { sprite, bitmap });
      this.changed();
    }).catch(() => {});
  }
  sprite(id) {
    let s = this.sprites.get(id);
    if (!s) { this.sprites.set(id, s = {}); this.loadSprite(id, s); }
    return s.sprite && s.bitmap ? s : null;
  }
  /** Current frame of the standing NPC, or null */
  npcFrame(id, time) {
    const s = this.sprite(id), frames = s?.sprite.actions[0]?.frames.filter(f => f.w > 0);
    if (!frames?.length) return null;
    let t = time % (frames.reduce((n, f) => n + (f.delay || 100), 0) || 1);
    return { bitmap: s.bitmap, frame: frames.find(f => (t -= f.delay || 100) < 0) ?? frames[0] };
  }

  /**
   * How a background layer lies on the map while the view is at cam: world = position * scale + (dx, dy).
   * The client moves a layer by scroll * (layer - screen) / (map - screen). A view larger than the layer stretches it.
   */
  layerPlace(model, i, cam, view) {
    const b = model.lists.backgrounds[i], { width, height } = model.info;
    const vw = Math.min(view.w, width), vh = Math.min(view.h, height), scale = Math.max(1, vw / (b.w || 1), vh / (b.h || 1));
    const axis = (pos, map, v, layer) => {
      const scroll = Math.max(0, Math.min(pos, map - v)), a = map - v > 0 ? map - v : 1, l = layer * scale - v > 0 ? layer * scale - v : 1;
      return scroll - scroll * l / a;
    };
    return { scale, dx: axis(cam.x, width, vw, b.w), dy: axis(cam.y, height, vh, b.h) };
  }

  /**
   * v: { cam: { x, y, zoom }, w, h (size in CSS pixels), ratio, time, visible: Set of layers, selected: Set of keys, hover, names }
   */
  draw(ctx, model, v) {
    const z = v.cam.zoom * v.ratio, view = { w: v.w / v.cam.zoom, h: v.h / v.cam.zoom }, { lists, info } = model;
    const W = Math.round(v.w * v.ratio), H = Math.round(v.h * v.ratio);
    this.places = lists.backgrounds.map((_, i) => this.layerPlace(model, i, v.cam, view));
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.clearRect(0, 0, W, H);
    const sx = x => Math.round((x - v.cam.x) * z), sy = y => Math.round((y - v.cam.y) * z);
    ctx.save();
    ctx.beginPath();
    ctx.rect(sx(0), sy(0), sx(info.width) - sx(0), sy(info.height) - sy(0));
    ctx.fillStyle = '#20262b';
    ctx.fill();
    ctx.clip(); // the game never shows what lies outside
    ctx.imageSmoothingEnabled = z < 1;

    // edges are rounded to pixels, otherwise there are gaps between the tiles
    const blit = (bitmap, srcX, srcY, w, h, x, y, scale = 1) => {
      const x0 = sx(x), y0 = sy(y), x1 = sx(x + w * scale), y1 = sy(y + h * scale);
      if (!bitmap || w <= 0 || h <= 0 || x1 <= 0 || y1 <= 0 || x0 >= W || y0 >= H || x1 <= x0 || y1 <= y0) return;
      ctx.drawImage(bitmap, srcX, srcY, w, h, x0, y0, x1 - x0, y1 - y0);
    };
    const inView = (x, y, w, h) => x + w > v.cam.x && y + h > v.cam.y && x < v.cam.x + view.w && y < v.cam.y + view.h;
    const tile = t => {
      if (!inView(t.x, t.y, t.w, t.h)) return;
      const draw = () => blit(this.picture(t.picture, t.format === 1), t.srcX, t.srcY, t.w, t.h, t.x, t.y);
      // shrinking mixes the edges with what is next to them in the picture; unmixed pixels below close the gaps this makes
      if (z < 1 && t.format !== 1) { ctx.imageSmoothingEnabled = false; draw(); ctx.imageSmoothingEnabled = true; }
      draw();
    };
    const animation = (a, p = { scale: 1, dx: 0, dy: 0 }) => {
      const x = a.x * p.scale + p.dx, y = a.y * p.scale + p.dy;
      if (!inView(x, y, a.w * p.scale, a.h * p.scale)) return;
      if (a.type === 2 || a.type === 4) ctx.globalCompositeOperation = 'lighter';
      for (const { frame, alpha } of framesNow(a, v.time)) {
        ctx.globalAlpha = alpha;
        blit(this.picture(frame.picture, isTransparent(a.type)), frame.srcX, frame.srcY, a.w, a.h, x, y, p.scale);
      }
      ctx.globalAlpha = 1;
      ctx.globalCompositeOperation = 'source-over';
    };

    lists.backgrounds.forEach((b, i) => {
      const p = this.places[i];
      if (v.visible.has('background')) for (const t of b.parts) blit(this.picture(t.picture, i > 0), t.srcX, t.srcY, t.w, t.h, t.x * p.scale + p.dx, t.y * p.scale + p.dy, p.scale);
      if (v.visible.has('animations')) for (const a of lists.animations) if (a.layer === i) animation(a, p);
    });
    if (v.visible.has('tiles')) lists.tiles.forEach(tile);
    if (v.visible.has('animations')) for (const a of lists.animations) if (a.layer >= MAP_LAYER || a.layer >= lists.backgrounds.length) animation(a);
    const standing = [];
    if (v.visible.has('objects')) {
      for (const t of lists.tilesFront) standing.push([t.y + t.h, () => tile(t)]);
      for (const a of lists.animationsFront) standing.push([a.y + a.h, () => animation(a)]);
    }
    if (v.visible.has('npcs')) for (const s of lists.spawns) standing.push([s.at[1], () => this.npc(ctx, s, sx, sy, z, v.time)]);
    standing.sort((a, b) => a[0] - b[0]);
    for (const [, draw] of standing) draw();
    ctx.restore();
    this.overlay(ctx, model, v, sx, sy, z);
  }

  npc(ctx, s, sx, sy, z, time) {
    const f = this.npcFrame(s.npc, time), x = sx(s.at[0]), y = sy(s.at[1]);
    if (f) return drawFrame(ctx, f.bitmap, f.frame, x, y, { scale: z });
    ctx.fillStyle = this.color('spawns', s);
    ctx.globalAlpha = 0.75;
    ctx.fillRect(x - 12 * z, y - 40 * z, 24 * z, 40 * z);
    ctx.globalAlpha = 1;
  }
  color(kind, o) { return kind === 'spawns' ? this.monster(o.npc) ? COLORS.monster : COLORS.npc : COLORS[kind] ?? COLORS.other; }

  /** Rectangle of an object on the map, with the current shift of its background layer */
  worldRect(model, key) {
    const r = model.rect(key), l = model.layerOf(key), p = l >= 0 && this.places?.[l];
    return p ? { x: r.x * p.scale + p.dx, y: r.y * p.scale + p.dy, w: r.w * p.scale, h: r.h * p.scale } : r;
  }
  spriteRect(s) {
    const f = this.npcFrame(s.npc, 0)?.frame;
    return f ? { x: s.at[0] + f.ox, y: s.at[1] + f.oy, w: f.w, h: f.h } : { x: s.at[0] - 12, y: s.at[1] - 40, w: 24, h: 40 };
  }

  overlay(ctx, model, v, sx, sy, z) {
    const r = v.ratio, box = (o, color, fill) => {
      const x = sx(o.x) + 0.5, y = sy(o.y) + 0.5, w = sx(o.x + o.w) - sx(o.x), h = sy(o.y + o.h) - sy(o.y);
      if (fill) { ctx.globalAlpha = 0.14; ctx.fillStyle = color; ctx.fillRect(x, y, w, h); ctx.globalAlpha = 1; }
      ctx.strokeStyle = color;
      ctx.strokeRect(x, y, w, h);
    };
    ctx.lineWidth = r;
    for (const kind of ['effects', 'returnPoints', 'portals', 'spawns']) if (v.visible.has(KINDS[kind].layer)) {
      for (const o of model.lists[kind]) { ctx.globalAlpha = kind === 'spawns' ? 0.45 : 0.9; box(o, this.color(kind, o), kind !== 'spawns'); }
    }
    ctx.globalAlpha = 1;
    if (v.visible.has('ground')) for (const f of model.lists.footholds) {
      const [a, b] = groundLine(f), x0 = sx(a[0]), x1 = sx(b[0]);
      if (x1 < 0 || x0 > v.w * r) continue;
      for (const [color, width] of [['#000a', 4 * r], [f.needsNpc ? '#ffffff' : f.type === 6 ? '#ffb86b' : COLORS.footholds, 2 * r]]) {
        ctx.beginPath(); ctx.moveTo(x0, sy(a[1])); ctx.lineTo(x1, sy(b[1])); ctx.strokeStyle = color; ctx.lineWidth = width; ctx.stroke();
      }
    }
    ctx.lineWidth = r;
    this.links = [];
    if (v.names) this.names(ctx, model, v, sx, sy);

    if (v.hover && model.has(v.hover) && !v.selected.has(v.hover)) { ctx.setLineDash([4 * r, 3 * r]); box(this.outline(model, v.hover), '#ffffff'); ctx.setLineDash([]); }
    for (const key of v.selected) if (model.has(key)) {
      const o = this.worldRect(model, key);
      if (parseKey(key).kind === 'spawns') box(this.spriteRect(model.get(key)), '#ffffff');
      ctx.lineWidth = 4 * r; box(o, '#000000aa');
      ctx.lineWidth = 2 * r; box(o, '#ff5ec4');
      ctx.lineWidth = r;
    }
    if (v.handles) for (const [x, y] of v.handles) {
      ctx.fillStyle = '#ffffff'; ctx.strokeStyle = '#b3126f'; ctx.lineWidth = 1.5 * r;
      ctx.fillRect((x - 4) * r, (y - 4) * r, 8 * r, 8 * r); ctx.strokeRect((x - 4) * r, (y - 4) * r, 8 * r, 8 * r);
    }
    if (v.marquee) { ctx.setLineDash([5 * r, 4 * r]); ctx.lineWidth = r; box(v.marquee, '#ffffff', true); ctx.setLineDash([]); }
  }
  outline(model, key) { return parseKey(key).kind === 'spawns' ? this.spriteRect(model.get(key)) : this.worldRect(model, key); }

  names(ctx, model, v, sx, sy) {
    const r = v.ratio, taken = [];
    ctx.font = `600 ${12 * r}px "Segoe UI", system-ui, sans-serif`;
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    const label = (text, x, y, color, map) => {
      const w = ctx.measureText(text).width + 10 * r, h = 18 * r, b = { x: x - w / 2, y: y - h, w, h };
      if (b.x > v.w * r || b.x + w < 0 || b.y > v.h * r || b.y + h < 0) return;
      // several monsters in one place: names which would cover each other are left out, except for the way out
      if (!map && taken.some(t => t.x < b.x + b.w && b.x < t.x + t.w && t.y < b.y + b.h && b.y < t.y + t.h)) return;
      taken.push(b);
      ctx.fillStyle = '#14181bd0'; ctx.fillRect(b.x, b.y, w, h);
      ctx.fillStyle = color; ctx.fillText(text, x, y - h / 2 + r);
      if (map) this.links.push({ x: b.x / r, y: b.y / r, w: w / r, h: h / r, map });
    };
    if (v.visible.has('portals')) for (const p of model.lists.portals) p.destinations.filter(Boolean).forEach((id, i, all) =>
      label(`→ ${nameOf('map', id) || `Map ${id}`}`, sx(p.x + p.w / 2), sy(p.y) - (4 + (all.length - 1 - i) * 20) * r, COLORS.portals, id));
    if (v.visible.has('npcs') && v.cam.zoom > 0.22) for (const s of model.lists.spawns) label(nameOf('npc', s.npc) || `NPC ${s.npc}`, sx(s.at[0]), sy(this.spriteRect(s).y) - 3 * r, this.color('spawns', s));
    if (v.visible.has('effects')) for (const e of model.lists.effects) label(`Effect ${e.kind}`, sx(e.x + e.w / 2), sy(e.y) - 3 * r, COLORS.effects);
    if (v.visible.has('points')) for (const p of model.lists.returnPoints) label('Return point', sx(p.x + p.w / 2), sy(p.y) - 3 * r, COLORS.returnPoints);
  }

  // ---- finding things
  /** Keys of everything at a point of the map, the best first */
  at(model, x, y, { visible, locked, zoom }) {
    const near = 6 / zoom, out = [], inner = [];
    const inside = (r, m = 0) => x >= r.x - m && x <= r.x + r.w + m && y >= r.y - m && y <= r.y + r.h + m;
    const edge = r => inside(r, near) && !(x > r.x + near && x < r.x + r.w - near && y > r.y + near && y < r.y + r.h - near);
    for (const [kind, k] of Object.entries(KINDS)) {
      if (!visible.has(k.layer) || locked.has(k.layer)) continue;
      let hits = [];
      model.lists[kind].forEach((o, i) => {
        const key = keyOf(kind, i);
        if (kind === 'spawns') { if (inside(this.spriteRect(o))) hits.push([o.at[1], key]); else if (inside(o)) (edge(o) ? out : inner).push(key); }
        else if (kind === 'footholds') {
          const [a, b] = groundLine(o), t = Math.max(0, Math.min(1, (x - a[0]) / (b[0] - a[0] || 1)));
          if (Math.hypot(x - a[0] - t * (b[0] - a[0]), y - a[1] - t * (b[1] - a[1])) <= near) hits.push([0, key]);
        } else if (inside(this.worldRect(model, key)) && (!k.picture || this.solid(model, key, x, y))) hits.push([k.layer === 'objects' ? o.y + o.h : i, key]);
      });
      out.push(...hits.sort((a, b) => b[0] - a[0] || parseKey(b[1]).index - parseKey(a[1]).index).map(h => h[1]));
    }
    return [...out, ...inner];
  }
  /** Whether a picture isn't transparent at this point */
  solid(model, key, x, y) {
    const { kind } = parseKey(key), o = model.get(key), r = this.worldRect(model, key), scale = r.w / (o.w || 1);
    const src = KINDS[kind].picture === 'tile' ? o : o.frames[0];
    if (!src) return true;
    const bitmap = this.picture(src.picture, isTransparent(KINDS[kind].picture === 'tile' ? o.format : o.type));
    if (!bitmap) return true;
    this.probe ??= new OffscreenCanvas(1, 1).getContext('2d', { willReadFrequently: true });
    this.probe.clearRect(0, 0, 1, 1);
    this.probe.drawImage(bitmap, Math.floor(src.srcX + (x - r.x) / scale), Math.floor(src.srcY + (y - r.y) / scale), 1, 1, 0, 0, 1, 1);
    return this.probe.getImageData(0, 0, 1, 1).data[3] > 20;
  }
}

export function groundLine(f) {
  if (f.type === 1) return [[f.x, f.y + f.h], [f.x + f.w, f.y]];
  if (f.type === 2) return [[f.x, f.y], [f.x + f.w, f.y + f.h]];
  const y = f.type === 6 ? f.y + f.h : f.y;
  return [[f.x, y], [f.x + f.w, y]];
}

/** The frames an animation shows at a time, with their opacity */
function framesNow(a, time) {
  const f = a.frames, ticks = time / TICK;
  if (!f.length) return [];
  if (a.type !== 4 && a.type !== 5) {
    let t = ticks % (f.reduce((n, x) => n + Math.max(0, x.delay), 0) || 1);
    return [{ frame: f.find(x => (t -= Math.max(0, x.delay)) < 0) ?? f[0], alpha: 1 }];
  }
  // the first picture starts at its lowest opacity, the second at its highest; the direction changes every cycle
  const period = Math.max(1, a.period), n = Math.floor(ticks / period), t = ticks - n * period, back = n % 2 === 1;
  const part = (from, to) => { const p = t <= from ? 0 : t >= to ? 1 : (t - from) / (to - from); return back ? 1 - p : p; };
  const mix = (low, high, p) => Math.max(0, Math.min(1, (low + (high - low) * p) / 100));
  return [{ frame: f[0], alpha: mix(a.lowA, a.highA, part(a.startA, a.endA)) }, f[1] && { frame: f[1], alpha: mix(a.lowB, a.highB, 1 - part(a.startB, a.endB)) }].filter(Boolean);
}
