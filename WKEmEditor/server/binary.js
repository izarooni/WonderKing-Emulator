// Low level helpers shared by every format: numbers, text code pages and the file checksum.

export class UserError extends Error {
  constructor(message, status = 400) { super(message); this.status = status; }
}

export const TYPES = {
  u8: { size: 1, min: 0, max: 0xFF, get: (b, o) => b.readUInt8(o), set: (b, o, v) => b.writeUInt8(v, o) },
  i8: { size: 1, min: -0x80, max: 0x7F, get: (b, o) => b.readInt8(o), set: (b, o, v) => b.writeInt8(v, o) },
  u16: { size: 2, min: 0, max: 0xFFFF, get: (b, o) => b.readUInt16LE(o), set: (b, o, v) => b.writeUInt16LE(v, o) },
  i16: { size: 2, min: -0x8000, max: 0x7FFF, get: (b, o) => b.readInt16LE(o), set: (b, o, v) => b.writeInt16LE(v, o) },
  u32: { size: 4, min: 0, max: 0xFFFFFFFF, get: (b, o) => b.readUInt32LE(o), set: (b, o, v) => b.writeUInt32LE(v, o) },
  i32: { size: 4, min: -0x80000000, max: 0x7FFFFFFF, get: (b, o) => b.readInt32LE(o), set: (b, o, v) => b.writeInt32LE(v, o) },
  f32: { size: 4, float: true, get: (b, o) => Math.fround(b.readFloatLE(o)), set: (b, o, v) => b.writeFloatLE(v, o) },
};

export function readNumber(type, buf, off) {
  const v = TYPES[type].get(buf, off);
  // shortest text that gives the same 32 bit float, 0.1 instead of 0.10000000149011612
  if (TYPES[type].float && Number.isFinite(v)) {
    for (let p = 6; p <= 9; p++) { const s = Number(v.toPrecision(p)); if (Math.fround(s) === v) return s; }
  }
  return v;
}

export function writeNumber(type, buf, off, value, name = 'value') {
  const t = TYPES[type];
  const v = typeof value === 'boolean' ? +value : typeof value === 'string' && value.trim() !== '' ? Number(value) : value;
  if (typeof v !== 'number' || !Number.isFinite(v)) throw new UserError(`${name}: "${value}" is not a number`);
  if (!t.float) {
    if (!Number.isInteger(v)) throw new UserError(`${name}: ${v} must be a whole number`);
    if (v < t.min || v > t.max) throw new UserError(`${name}: ${v} is outside ${t.min} to ${t.max}`);
  }
  t.set(buf, off, v);
}

// ---- text. The US client uses Windows-1252; names left over from the Korean version are cp949.
const decoders = { cp1252: new TextDecoder('windows-1252'), cp949: new TextDecoder('euc-kr') };
const encoders = {};
function encoderFor(enc) {
  if (encoders[enc]) return encoders[enc];
  const map = new Map(), dec = decoders[enc];
  for (let i = 0; i < 256; i++) {
    const s = dec.decode(Uint8Array.of(i));
    if (s.length === 1 && s !== '\uFFFD' && !map.has(s)) map.set(s, [i]);
  }
  if (enc === 'cp949') {
    for (let a = 0x81; a <= 0xFE; a++) for (let b = 0x41; b <= 0xFE; b++) {
      const s = dec.decode(Uint8Array.of(a, b));
      if (s.length === 1 && s !== '\uFFFD' && !map.has(s)) map.set(s, [a, b]);
    }
  }
  return encoders[enc] = map;
}
export function decodeText(buf, enc = 'cp1252') { return decoders[enc].decode(buf); }
export function encodeText(text, enc = 'cp1252', name = 'text') {
  const map = encoderFor(enc), out = [];
  for (const ch of text) {
    const bytes = map.get(ch);
    if (!bytes) throw new UserError(`${name}: the game can't store the character "${ch}"`);
    out.push(...bytes);
  }
  return Buffer.from(out);
}
/** Text up to the first NUL */
export function readString(buf, off, len, enc) {
  let end = off;
  while (end < off + len && buf[end] !== 0) end++;
  return decodeText(buf.subarray(off, end), enc);
}
/** Keeps the bytes after the NUL if the text is unchanged, the files have leftovers there */
export function writeString(buf, off, len, text, enc, name) {
  text = String(text);
  if (readString(buf, off, len, enc) === text) return;
  const bytes = encodeText(text, enc, name);
  if (bytes.includes(0)) throw new UserError(`${name}: the text contains a zero character`);
  if (bytes.length > len - 1) throw new UserError(`${name}: ${bytes.length} bytes, the limit is ${len - 1}`);
  buf.fill(0, off, off + len);
  bytes.copy(buf, off);
}

// ---- checksum: int32 at 0 is the signed sum of all bytes from offset 4
export function checksum(buf) {
  let sum = 0;
  for (let i = 4; i < buf.length; i++) { const x = buf[i]; sum += x > 127 ? x - 256 : x; }
  return sum | 0;
}
export const hasChecksum = buf => buf.length > 4 && buf.readInt32LE(0) === checksum(buf);
export function seal(buf) { buf.writeInt32LE(checksum(buf), 0); return buf; }

export function xorCopy(buf) {
  const out = Buffer.allocUnsafe(buf.length);
  for (let i = 0; i < buf.length; i++) out[i] = buf[i] ^ 0xC5;
  return out;
}
