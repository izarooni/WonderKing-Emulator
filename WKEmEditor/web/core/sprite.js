// Pictures of game objects: animations of NPCs, pets and equipment, icons of items and skills.
import { get, isDirty, nameOf, on, picUrl } from './api.js';
import { h } from './ui.js';

const sprites = new Map(), pictures = new Map(), ready = new Map();
let icons = null;
on('change', () => { // edits may concern any of them; pictures only when they are or were edited
  sprites.clear();
  icons = null;
  for (const [k, p] of pictures) if (p.dirty || isDirty(p.path)) { pictures.delete(k); ready.delete(p.path); }
});

/**
 * Animation data of an object, cached. type: 'npc' | 'pet' | 'wear' | 'character'. For wear, id is the item; layer 0 to 2.
 * Promise of { type, id, pic: 'picdata/npcpic_45.dat', actions: [{ name, index, frames: [{ x, y, w, h, ox, oy, delay, pic }] }] } or null.
 * The first action is the one for standing. x, y, w, h: rectangle in the picture. ox, oy: from the object's position (its feet)
 * to the frame's top left. delay in ms. Some objects use several pictures: frame.pic is the right one, drawFrame takes care of it.
 */
export function getSprite(type, id, layer = 0) {
  const k = `${type}/${id}/${layer}`;
  if (!sprites.has(k)) sprites.set(k, get('sprite', { type, id, layer }).then(r => r.sprite).catch(e => { sprites.delete(k); throw e; }));
  return sprites.get(k);
}
/** Loads (and caches) a picture as an ImageBitmap, null if there is none. Reloaded when the picture was edited. */
export function loadPicture(path, format) {
  if (!path) return Promise.resolve(null);
  const k = `${path}|${format ?? ''}`;
  if (!pictures.has(k)) {
    const entry = { path, dirty: isDirty(path) };
    entry.promise = fetch(picUrl(path, { format })).then(r => r.ok ? r.blob().then(b => createImageBitmap(b)) : null).catch(() => null);
    entry.promise.then(b => { if (b && pictures.get(k) === entry && !format) ready.set(path, b); });
    pictures.set(k, entry);
  }
  return pictures.get(k).promise;
}
/** Loads all pictures of a sprite, so that every frame can be drawn. Resolves to the main one */
export async function loadSprite(sprite) {
  const [main] = await Promise.all([loadPicture(sprite.pic), ...(sprite.pics ?? []).map(p => loadPicture(p))]);
  return main;
}
/** Draws one frame on a canvas context so that the feet are at x, y. bitmap from loadPicture(sprite.pic) */
export function drawFrame(ctx, bitmap, frame, x, y, { flip = false, scale = 1 } = {}) {
  if (!frame) return;
  let image = bitmap;
  if (frame.pic !== undefined) {
    image = frame.pic ? ready.get(frame.pic) : null;
    if (!image && frame.pic) loadPicture(frame.pic);
  }
  if (!image || frame.w <= 0 || frame.h <= 0) return;
  ctx.save();
  ctx.imageSmoothingEnabled = false;
  ctx.translate(x, y);
  ctx.scale(flip ? -scale : scale, scale);
  ctx.drawImage(image, frame.x, frame.y, frame.w, frame.h, frame.ox, frame.oy, frame.w, frame.h);
  ctx.restore();
}

const visible = new IntersectionObserver(list => { for (const e of list) if (e.isIntersecting) { visible.unobserve(e.target); e.target.paint?.(); } }, { rootMargin: '200px' });
/** Canvas that paints itself once it is visible, and again after changes */
function lazyCanvas(size, title, paint) {
  const ratio = Math.min(2, devicePixelRatio || 1);
  const c = h('canvas.pixel', { width: size * ratio, height: size * ratio, title, style: { width: `${size}px`, height: `${size}px`, display: 'inline-block', verticalAlign: 'middle' } });
  let painted = false;
  c.paint = async () => {
    painted = true;
    const ctx = c.getContext('2d');
    const found = await paint(async (bitmap, r) => {
      ctx.clearRect(0, 0, c.width, c.height);
      if (!bitmap || !r || r.w <= 0 || r.h <= 0) return;
      const s = Math.min(c.width / r.w, c.height / r.h, 2 * ratio), w = r.w * s, d = r.h * s;
      ctx.imageSmoothingEnabled = s < 1;
      ctx.imageSmoothingQuality = 'high';
      ctx.drawImage(bitmap, r.x, r.y, r.w, r.h, (c.width - w) / 2, (c.height - d) / 2, w, d);
    }).catch(() => null);
    if (!found) ctx.clearRect(0, 0, c.width, c.height);
  };
  visible.observe(c);
  const off = on('change', () => { if (!c.isConnected) return painted && off(); if (painted) c.paint(); });
  c.dispose = () => { off(); visible.unobserve(c); };
  return c;
}
/** Element with a still picture of the object, fitted into size x size. Draws itself when scrolled into view. */
export const spriteThumb = (type, id, size = 28) => lazyCanvas(size, nameOf(type === 'wear' ? 'item' : type, id), async draw => {
  const s = await getSprite(type, id), f = s?.actions[0].frames.find(x => x.pic && x.w > 0) ?? s?.actions.flatMap(a => a.frames).find(x => x.pic && x.w > 0);
  if (!f) return false;
  await draw(await loadPicture(f.pic), f);
  return true;
});

const SKILL_SHEETS = [[0, 1], [256, 2], [512, 3]]; // [004E3C00]: 16 by 16 icons on each
/** Where the icon of an item or skill is: { pic, x, y, w, h } or null */
export async function iconSource(type, id) {
  if (type === 'skill') {
    const [from, sheet] = SKILL_SHEETS.findLast(([n]) => id >= n);
    const n = id - from;
    return n < 256 ? { pic: `picdata/magicpic_${sheet}.dat`, x: n % 16 * 32, y: (n >> 4) * 32, w: 32, h: 32 } : null;
  }
  icons ??= get('icons');
  const i = (await icons)[id];
  return i?.[4] ? { pic: `picdata/itempic_${i[4]}.dat`, x: i[0], y: i[1], w: i[2], h: i[3] } : null;
}
/** Element with the inventory icon of an item or the icon of a skill */
export const iconThumb = (type, id, size = 28) => lazyCanvas(size, nameOf(type, id), async draw => {
  const i = await iconSource(type, id);
  if (!i) return false;
  await draw(await loadPicture(i.pic), i);
  return true;
});

/** Element which plays an action. action: index in sprite.actions. Has setAction(index), setSprite(sprite) and dispose(). */
export function spritePlayer(type, id, { action = 0, scale = 1, width = 240, height = 200, layer = 0 } = {}) {
  const c = h('canvas.pixel.checker', { width, height, style: { borderRadius: '6px', maxWidth: '100%' } }), ctx = c.getContext('2d');
  let sprite = null, bitmap = null, frame = 0, since = performance.now(), raf = 0, dead = false;
  const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
  async function load() {
    sprite = await getSprite(type, id, layer).catch(() => null);
    bitmap = sprite && await loadSprite(sprite);
    frame = 0;
    if (still) paint();
  }
  function paint() {
    ctx.clearRect(0, 0, width, height);
    const a = sprite?.actions[action] ?? sprite?.actions[0];
    if (!a) return;
    const all = a.frames, top = Math.min(...all.map(f => f.oy)), bottom = Math.max(...all.map(f => f.oy + f.h)), left = Math.min(...all.map(f => f.ox)), right = Math.max(...all.map(f => f.ox + f.w));
    const s = Math.min(scale, width / Math.max(1, right - left), height / Math.max(1, bottom - top));
    drawFrame(ctx, bitmap, all[frame % all.length], Math.round(width / 2 - (left + right) / 2 * s), Math.round(height / 2 - (top + bottom) / 2 * s), { scale: s });
  }
  function tick(now) {
    if (dead) return;
    const a = sprite?.actions[action] ?? sprite?.actions[0];
    if (a) { const n = a.frames.length; frame %= n; if (now - since >= a.frames[frame].delay) { frame = (frame + 1) % n; since = now; } paint(); }
    raf = requestAnimationFrame(tick);
  }
  c.setAction = i => { action = i; frame = 0; since = performance.now(); if (still) paint(); };
  const off = on('change', load);
  c.dispose = () => { dead = true; cancelAnimationFrame(raf); off(); };
  c.ready = load();
  if (!still) raf = requestAnimationFrame(tick);
  return c;
}
