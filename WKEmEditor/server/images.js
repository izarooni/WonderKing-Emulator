// picdata files are the bare pixels of a texture, without any header. Format and size follow from the name and the
// amount of bytes [0041CF10, 0041C400]. Only mapnamepic files are made of runs [0041C860].
import zlib from 'node:zlib';
import fs from 'node:fs';
import { promisify } from 'node:util';
import { UserError } from './binary.js';

const deflate = promisify(zlib.deflate);
/**
 * Magenta fills the space between the sprites of A1R5G5B5 sheets. The client doesn't know about it: inside of a sprite it
 * would be drawn, transparent pixels are 0. Here it decodes to a transparent pixel which still has the colour
 * (255, 0, 255, 0), so that copying and writing back doesn't change it, while any other transparent pixel becomes 0.
 */
export const COLOR_KEY = 0xFC1F;
const slots = JSON.parse(fs.readFileSync(new URL('./data/ui-slots.json', import.meta.url), 'utf8'));
const known = new Map();
// files the client doesn't load as A1R5G5B5, or not at all, but which contain A4R4G4B4: in A1R5G5B5 they would have visible
// colours without the alpha bit, which none of the others has
for (const f of JSON.parse(fs.readFileSync(new URL('./data/pictures-4444.json', import.meta.url), 'utf8'))) known.set(f, 'A4R4G4B4');
for (const s of Object.values(slots)) for (const f of s.files) if (s.format) known.set(f.toLowerCase(), s.format);
known.set('picdata/0_minimappic_0.dat', 'R5G6B5');

const RUNS = /^picdata\/mapnamepic_\d+\.dat$/;
const RUNS_END = 0xFE01, RUNS_SIZE = 512;
const SIZES = new Map([4096, 2048, 1024, 512, 256, 128, 64, 32, 16].map(n => [n * n, n]));
const BITS16 = ['A1R5G5B5', 'A4R4G4B4', 'R5G6B5'];

/** { format, width, height } or null if the file isn't a texture */
export function pictureInfo(path, size) {
  if (!/^(picdata)\/.*\.dat$/i.test(path)) return null;
  const name = path.toLowerCase();
  if (size === 4 << 20) return { format: 'A8R8G8B8', width: 1024, height: 1024 }; // [0041C400], whatever the name says
  if (RUNS.test(name)) return { format: 'RUNS', width: RUNS_SIZE, height: RUNS_SIZE };
  let format = known.get(name);
  if (!format) format = /_8b\.dat$/.test(name) ? 'DXT5' : /_1b\.dat$/.test(name) ? 'DXT1' : /_op\.dat$/.test(name) ? 'R5G6B5' : 'A1R5G5B5';
  const pixels = format === 'DXT5' ? size : format === 'DXT1' ? size * 2 : size / 2;
  if (SIZES.has(pixels)) return { format, width: SIZES.get(pixels), height: SIZES.get(pixels) };
  if (SIZES.has(pixels * 2)) { const w = SIZES.get(pixels * 2); return { format, width: w, height: w / 2 }; } // 512x256, 256x128, 128x64
  return null;
}

/** The formats a file with this info could also be shown as */
export const alternatives = info => BITS16.includes(info.format) ? BITS16 : [info.format];

const x5 = v => v << 3 | v >> 2, x6 = v => v << 2 | v >> 4;
export function decode(buf, { format, width, height }) {
  const out = Buffer.alloc(width * height * 4);
  if (format === 'A8R8G8B8') {
    for (let o = 0; o < out.length; o += 4) { out[o] = buf[o + 2]; out[o + 1] = buf[o + 1]; out[o + 2] = buf[o]; out[o + 3] = buf[o + 3]; }
    return out;
  }
  if (format === 'RUNS') { buf = unpackRuns(buf); }
  if (format === 'RUNS' || BITS16.includes(format)) {
    for (let i = 0, o = 0; o < out.length; i += 2, o += 4) {
      const v = buf[i] | buf[i + 1] << 8;
      if (format === 'A1R5G5B5') {
        out[o] = x5(v >> 10 & 31); out[o + 1] = x5(v >> 5 & 31); out[o + 2] = x5(v & 31);
        out[o + 3] = v & 0x8000 && v !== COLOR_KEY ? 255 : 0;
      } else if (format === 'A4R4G4B4') {
        out[o] = (v >> 8 & 15) * 17; out[o + 1] = (v >> 4 & 15) * 17; out[o + 2] = (v & 15) * 17; out[o + 3] = (v >> 12) * 17;
      } else {
        out[o] = x5(v >> 11); out[o + 1] = format === 'RUNS' ? x5(v >> 6 & 31) : x6(v >> 5 & 63); out[o + 2] = x5(v & 31);
        out[o + 3] = format === 'R5G6B5' || v & 0xFFDF ? 255 : 0;
      }
    }
    return out;
  }
  const dxt5 = format === 'DXT5', blockSize = dxt5 ? 16 : 8, c = new Uint8Array(16), a = new Uint8Array(8);
  for (let by = 0, p = 0; by < height; by += 4) for (let bx = 0; bx < width; bx += 4, p += blockSize) {
    const q = dxt5 ? p + 8 : p, c0 = buf[q] | buf[q + 1] << 8, c1 = buf[q + 2] | buf[q + 3] << 8;
    palette(c0, c1, dxt5 || c0 > c1, c);
    if (dxt5) alphas(buf[p], buf[p + 1], a);
    for (let y = 0; y < 4; y++) for (let x = 0; x < 4; x++) {
      const n = y * 4 + x, k = (buf[q + 4 + y] >> x * 2 & 3) * 4, o = ((by + y) * width + bx + x) * 4;
      out[o] = c[k]; out[o + 1] = c[k + 1]; out[o + 2] = c[k + 2]; out[o + 3] = c[k + 3];
      if (dxt5) { const bit = n * 3, w = buf[p + 2 + (bit >> 3)] | (bit >> 3 < 5 ? buf[p + 3 + (bit >> 3)] : 0) << 8; out[o + 3] = a[w >> (bit & 7) & 7]; }
    }
  }
  return out;
}
/** uint16 x, y, count, then count pixels in R5G6B5 (the client drops the lowest green bit and takes 0 as transparent) */
function unpackRuns(buf) {
  const out = Buffer.alloc(RUNS_SIZE * RUNS_SIZE * 2);
  for (let p = 0; p + 2 <= buf.length && buf.readUInt16LE(p) !== RUNS_END;) {
    if (p + 6 > buf.length) throw new UserError('the picture ends within a run');
    const x = buf.readUInt16LE(p), y = buf.readUInt16LE(p + 2), n = buf.readUInt16LE(p + 4), at = (y * RUNS_SIZE + x) * 2;
    if (at + n * 2 > out.length || p + 6 + n * 2 > buf.length) throw new UserError('a run is outside of the picture');
    buf.copy(out, at, p + 6, p + 6 + n * 2);
    p += 6 + n * 2;
  }
  return out;
}
function packRuns(px) {
  const parts = [], end = Buffer.alloc(2);
  for (let y = 0; y < RUNS_SIZE; y++) for (let x = 0; x < RUNS_SIZE;) {
    const at = i => px.readUInt16LE((y * RUNS_SIZE + i) * 2);
    if (!at(x)) { x++; continue; }
    let e = x;
    while (e < RUNS_SIZE && at(e)) e++;
    const head = Buffer.alloc(6);
    head.writeUInt16LE(x, 0); head.writeUInt16LE(y, 2); head.writeUInt16LE(e - x, 4);
    parts.push(head, px.subarray((y * RUNS_SIZE + x) * 2, (y * RUNS_SIZE + e) * 2));
    x = e;
  }
  // the client reads one run before it looks for the end, a file without any would crash it
  if (!parts.length) parts.push(Buffer.from([0, 0, 0, 0, 0, 0]));
  end.writeUInt16LE(RUNS_END);
  return Buffer.concat([...parts, end]);
}
function palette(c0, c1, four, c) {
  for (const [v, k] of [[c0, 0], [c1, 4]]) {
    const g = v >> 5 & 63;
    c[k] = x5(v >> 11); c[k + 1] = g << 2 | g >> 4; c[k + 2] = x5(v & 31); c[k + 3] = 255;
  }
  for (let i = 0; i < 3; i++) {
    c[8 + i] = four ? (2 * c[i] + c[4 + i]) / 3 : (c[i] + c[4 + i]) / 2;
    c[12 + i] = four ? (c[i] + 2 * c[4 + i]) / 3 : 0;
  }
  c[11] = 255; c[15] = four ? 255 : 0;
}
function alphas(a0, a1, a) {
  a[0] = a0; a[1] = a1;
  if (a0 > a1) for (let i = 1; i < 7; i++) a[1 + i] = ((7 - i) * a0 + i * a1) / 7;
  else { for (let i = 1; i < 5; i++) a[1 + i] = ((5 - i) * a0 + i * a1) / 5; a[6] = 0; a[7] = 255; }
}

/**
 * Writes RGBA pixels into the rectangle x, y, w, h of a copy of the texture. Pixels which decode to the same colour
 * keep their bytes, and only blocks with a difference are compressed again, so untouched parts never lose quality.
 */
export function encode(old, info, rgba, x = 0, y = 0, w = info.width, h = info.height) {
  const { format, width, height } = info;
  if (!(x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= width && y + h <= height)) throw new UserError('the picture is outside of the texture');
  if (rgba.length !== w * h * 4) throw new UserError(`expected ${w * h * 4} bytes of pixels, got ${rgba.length}`);
  const runs = format === 'RUNS', out = runs ? unpackRuns(old) : Buffer.from(old), now = decode(old, info);
  const isKey = (b, i) => b[i] === 255 && b[i + 1] === 0 && b[i + 2] === 255 && b[i + 3] === 0;
  const same = (o, i) => now[o + 3] === rgba[i + 3] && (rgba[i + 3] === 0 ? isKey(now, o) === isKey(rgba, i)
    : now[o] === rgba[i] && now[o + 1] === rgba[i + 1] && now[o + 2] === rgba[i + 2]);
  if (format === 'A8R8G8B8') {
    for (let r = 0; r < h; r++) for (let q = 0; q < w; q++) {
      const i = (r * w + q) * 4, o = ((y + r) * width + x + q) * 4;
      out[o] = rgba[i + 2]; out[o + 1] = rgba[i + 1]; out[o + 2] = rgba[i]; out[o + 3] = rgba[i + 3];
    }
    return out;
  }
  if (runs || BITS16.includes(format)) {
    let changed = false;
    for (let r = 0; r < h; r++) for (let q = 0; q < w; q++) {
      const i = (r * w + q) * 4, px = (y + r) * width + x + q;
      if (same(px * 4, i)) continue;
      const R = rgba[i], G = rgba[i + 1], B = rgba[i + 2], A = rgba[i + 3];
      let v;
      if (format === 'A1R5G5B5') {
        v = A < 128 ? (isKey(rgba, i) ? COLOR_KEY : 0) : 0x8000 | to(R, 31) << 10 | to(G, 31) << 5 | to(B, 31);
        if (A >= 128 && v === COLOR_KEY) v = 0xFC3F; // visible magenta, one step beside the filling
      } else if (format === 'A4R4G4B4') v = to(A, 15) << 12 | to(R, 15) << 8 | to(G, 15) << 4 | to(B, 15);
      else if (runs) v = A < 128 ? 0 : (to(R, 31) << 11 | to(G, 31) << 6 | to(B, 31)) || 0x0001; // black would be transparent
      else v = to565(R * A / 255, G * A / 255, B * A / 255);
      out.writeUInt16LE(v, px * 2);
      changed = true;
    }
    return runs ? changed ? packRuns(out) : Buffer.from(old) : out;
  }
  const dxt5 = format === 'DXT5', blockSize = dxt5 ? 16 : 8, block = new Uint8Array(64);
  for (let by = y & ~3; by < y + h; by += 4) for (let bx = x & ~3; bx < x + w; bx += 4) {
    let touched = false;
    for (let r = 0; r < 4; r++) for (let q = 0; q < 4; q++) {
      const o = ((by + r) * width + bx + q) * 4, k = (r * 4 + q) * 4, ix = bx + q - x, iy = by + r - y;
      const inside = ix >= 0 && iy >= 0 && ix < w && iy < h, i = (iy * w + ix) * 4;
      if (inside && !same(o, i)) touched = true;
      for (let n = 0; n < 4; n++) block[k + n] = inside ? rgba[i + n] : now[o + n];
    }
    if (touched) encodeBlock(block, dxt5, out, (by / 4 * (width / 4) + bx / 4) * blockSize);
  }
  return out;
}
const to = (v, max) => Math.round(v * max / 255);
const to565 = (r, g, b) => to(r, 31) << 11 | to(g, 63) << 5 | to(b, 31);

function encodeBlock(px, dxt5, out, p) {
  let q = p;
  const clear = !dxt5 && [...Array(16).keys()].some(i => px[i * 4 + 3] < 128);
  if (dxt5) {
    let lo = 255, hi = 0;
    for (let i = 3; i < 64; i += 4) { lo = Math.min(lo, px[i]); hi = Math.max(hi, px[i]); }
    const a = new Uint8Array(8);
    alphas(hi, lo, a);
    let bits = 0n;
    for (let i = 0; i < 16; i++) {
      let best = 0, d = 999;
      for (let n = 0; n < 8; n++) { const e = Math.abs(a[n] - px[i * 4 + 3]); if (e < d) { d = e; best = n; } }
      bits |= BigInt(best) << BigInt(i * 3);
    }
    out[p] = hi; out[p + 1] = lo;
    for (let i = 0; i < 6; i++) out[p + 2 + i] = Number(bits >> BigInt(i * 8) & 255n);
    q = p + 8;
  }
  // end points: extremes along the principal axis of the visible colours
  const pts = [];
  for (let i = 0; i < 16; i++) if (px[i * 4 + 3] >= (dxt5 ? 1 : 128)) pts.push([px[i * 4], px[i * 4 + 1], px[i * 4 + 2]]);
  if (!pts.length) { out.fill(0, q, q + 8); if (!dxt5) out.fill(255, q + 4, q + 8); return; }
  const mean = [0, 1, 2].map(k => pts.reduce((s, v) => s + v[k], 0) / pts.length);
  let axis = [1, 1, 1];
  for (let it = 0; it < 6; it++) {
    const n = [0, 0, 0];
    for (const v of pts) { const d = [0, 1, 2].reduce((s, k) => s + (v[k] - mean[k]) * axis[k], 0); for (let k = 0; k < 3; k++) n[k] += d * (v[k] - mean[k]); }
    const len = Math.hypot(...n);
    if (len < 1e-6) break;
    axis = n.map(v => v / len);
  }
  const dot = v => v[0] * axis[0] + v[1] * axis[1] + v[2] * axis[2];
  let lo = pts[0], hi = pts[0];
  for (const v of pts) { if (dot(v) < dot(lo)) lo = v; if (dot(v) > dot(hi)) hi = v; }
  let c0 = to565(...hi), c1 = to565(...lo);
  if (clear ? c0 > c1 : c0 < c1) [c0, c1] = [c1, c0];
  const c = new Uint8Array(16), four = dxt5 || c0 > c1;
  palette(c0, c1, four, c);
  out.writeUInt16LE(c0, q); out.writeUInt16LE(c1, q + 2);
  for (let y = 0; y < 4; y++) {
    let row = 0;
    for (let x = 0; x < 4; x++) {
      const i = (y * 4 + x) * 4;
      let best = 0, d = Infinity;
      if (clear && px[i + 3] < 128) best = 3;
      else for (let n = 0; n < (four ? 4 : 3); n++) {
        const e = (c[n * 4] - px[i]) ** 2 + (c[n * 4 + 1] - px[i + 1]) ** 2 + (c[n * 4 + 2] - px[i + 2]) ** 2;
        if (e < d) { d = e; best = n; }
      }
      row |= best << x * 2;
    }
    out[q + 4 + y] = row;
  }
}

/** A texture with nothing in it */
export function blank(info) {
  const { format, width, height } = info, n = width * height;
  if (format === 'RUNS') return Buffer.from([0, 0, 0, 0, 0, 0, 1, 0xFE]);
  const b = Buffer.alloc(format === 'DXT5' ? n : format === 'DXT1' ? n / 2 : format === 'A8R8G8B8' ? n * 4 : n * 2);
  if (format === 'DXT1') for (let i = 4; i < b.length; i += 8) b.fill(255, i, i + 4);
  return b;
}

export function crop(rgba, width, x, y, w, h) {
  const out = Buffer.allocUnsafe(w * h * 4);
  for (let r = 0; r < h; r++) rgba.copy(out, r * w * 4, ((y + r) * width + x) * 4, ((y + r) * width + x + w) * 4);
  return out;
}
/** Smaller copy with the average colours, for lists. { rgba, width, height } */
export function shrink(rgba, width, height, max) {
  const k = Math.ceil(Math.max(width, height) / max);
  if (k <= 1) return { rgba, width, height };
  const w = Math.floor(width / k), h = Math.floor(height / k), out = Buffer.alloc(w * h * 4);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    let r = 0, g = 0, b = 0, a = 0;
    for (let v = 0; v < k; v++) for (let u = 0, i = ((y * k + v) * width + x * k) * 4; u < k; u++, i += 4) {
      const p = rgba[i + 3];
      if (p) { r += rgba[i] * p; g += rgba[i + 1] * p; b += rgba[i + 2] * p; a += p; }
    }
    if (a) out.set([r / a, g / a, b / a, a / (k * k)], (y * w + x) * 4);
  }
  return { rgba: out, width: w, height: h };
}

// ---- PNG
export async function png(rgba, width, height) {
  const raw = Buffer.alloc((width * 4 + 1) * height);
  for (let y = 0; y < height; y++) rgba.copy(raw, y * (width * 4 + 1) + 1, y * width * 4, (y + 1) * width * 4);
  const head = Buffer.alloc(13);
  head.writeUInt32BE(width, 0); head.writeUInt32BE(height, 4); head[8] = 8; head[9] = 6;
  return Buffer.concat([Buffer.from('89504e470d0a1a0a', 'hex'), chunk('IHDR', head), chunk('IDAT', await deflate(raw, { level: 1 })), chunk('IEND', Buffer.alloc(0))]);
}
function chunk(type, data) {
  const body = Buffer.concat([Buffer.from(type, 'latin1'), data]), out = Buffer.alloc(body.length + 8);
  out.writeUInt32BE(data.length, 0); body.copy(out, 4); out.writeUInt32BE(zlib.crc32(body), body.length + 4);
  return out;
}
