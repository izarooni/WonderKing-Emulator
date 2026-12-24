import { UserError, encodeText } from '../binary.js';

export default function ({ get, ws }) {
  /** Next place of some bytes: ?path&from and hex=, text= or text= with enc=cp949. offset is -1 if there is none */
  get('/api/find', ({ query }) => {
    const b = ws.read(query.path), hex = query.hex?.replace(/\s+/g, '');
    if (hex !== undefined && (!hex || hex.length % 2 || /[^0-9a-f]/i.test(hex))) throw new UserError('That isn\'t hex. Example: 0A 00 FF');
    const needle = hex ? Buffer.from(hex, 'hex') : encodeText(query.text ?? '', query.enc || 'cp1252');
    if (!needle.length) throw new UserError('Nothing to search for');
    const from = Math.max(0, +query.from || 0), at = b.indexOf(needle, from);
    return { offset: at < 0 && from > 0 ? b.indexOf(needle) : at, length: needle.length };
  });
}
