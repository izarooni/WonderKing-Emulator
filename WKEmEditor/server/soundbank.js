// The sound effects: sound/wfhs.dat has 1500 records with the WAVEFORMATEX and the length of each sound, and sound/wfds.dat
// the samples one after another [00421B60, 004225E0]. A sound has no offset of its own, it begins where the one before ends.
import { UserError } from './binary.js';

export const INDEX = 'sound/wfhs.dat', DATA = 'sound/wfds.dat';
const COUNT = 1500, RECORD = 24;
export const CAPACITY = 80000000; // the client reads exactly this many bytes, so the file must not be shorter

export function list(index) {
  if (index.length < COUNT * RECORD) throw new UserError(`${INDEX} is too short`);
  const out = [];
  for (let id = 0, offset = 0; id < COUNT; id++) {
    const o = id * RECORD, size = index.readUInt32LE(o + 20);
    const s = { id, offset, size, tag: index.readUInt16LE(o), channels: index.readUInt16LE(o + 2), rate: index.readUInt32LE(o + 4), bits: index.readUInt16LE(o + 14) };
    s.seconds = size && s.rate && s.channels && s.bits ? size / (s.rate * s.channels * s.bits / 8) : 0;
    out.push(s);
    offset += size;
  }
  return out;
}
const entry = (index, id) => {
  const s = Number.isInteger(id) ? list(index)[id] : null;
  if (!s) throw new UserError(`there is no sound ${id}`, 404);
  return s;
};

export function toWav(index, data, id) {
  const s = entry(index, id);
  if (!s.size) throw new UserError(`sound ${id} is empty`, 404);
  const head = Buffer.alloc(44);
  head.write('RIFF', 0, 'latin1'); head.writeUInt32LE(36 + s.size, 4); head.write('WAVEfmt ', 8, 'latin1'); head.writeUInt32LE(16, 16);
  index.copy(head, 20, id * RECORD, id * RECORD + 16);
  head.write('data', 36, 'latin1'); head.writeUInt32LE(s.size, 40);
  return Buffer.concat([head, data.subarray(s.offset, s.offset + s.size)]);
}

export function parseWav(b) {
  if (b.length < 12 || b.toString('latin1', 0, 4) !== 'RIFF' || b.toString('latin1', 8, 12) !== 'WAVE') throw new UserError('this is not a WAV file');
  let format, samples;
  for (let p = 12; p + 8 <= b.length;) {
    const id = b.toString('latin1', p, p + 4), n = Math.min(b.readUInt32LE(p + 4), b.length - p - 8);
    if (id === 'fmt ' && n >= 16) format = b.subarray(p + 8, p + 24);
    if (id === 'data') samples = b.subarray(p + 8, p + 8 + n);
    p += 8 + n + (n & 1);
  }
  if (!format || !samples?.length) throw new UserError('the WAV file has no sound in it');
  const tag = format.readUInt16LE(0), channels = format.readUInt16LE(2), bits = format.readUInt16LE(14), align = channels * bits / 8;
  if (tag !== 1 || ![1, 2].includes(channels) || ![8, 16].includes(bits)) throw new UserError('the game needs uncompressed WAV with 8 or 16 bits, mono or stereo');
  return { format, bits, align, samples: samples.subarray(0, samples.length - samples.length % align) };
}

/**
 * Replaces a sound. A shorter one is filled up with silence to the old length, so nothing after it has to move. wav null
 * makes the sound silent. Returns the new { index, data }.
 */
export function replace(index, data, id, wav) {
  const s = entry(index, id), out = Buffer.from(index), o = id * RECORD;
  if (!wav) {
    if (!s.size) throw new UserError(`sound ${id} is empty already`);
    const quiet = Buffer.from(data);
    quiet.fill(s.bits === 8 ? 0x80 : 0, s.offset, s.offset + s.size);
    return { index: out, data: quiet };
  }
  const { format, bits, align, samples } = parseWav(wav);
  // the old length may not be a multiple of the new sample size
  const size = Math.max(samples.length, Math.ceil(s.size / align) * align);
  const used = list(index).reduce((n, x) => n + x.size, 0) + size - s.size;
  if (used > CAPACITY) throw new UserError(`the sounds would need ${used} bytes, the game has room for ${CAPACITY}`);
  const body = Buffer.alloc(size, bits === 8 ? 0x80 : 0);
  samples.copy(body);
  out.fill(0, o, o + RECORD);
  format.copy(out, o);
  out.writeUInt32LE(size, o + 20);
  return { index: out, data: Buffer.concat([data.subarray(0, s.offset), body, data.subarray(s.offset + s.size)]) };
}
