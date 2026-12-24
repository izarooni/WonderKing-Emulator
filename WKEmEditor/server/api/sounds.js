import { UserError } from '../binary.js';
import { CAPACITY, DATA, INDEX, list, replace, toWav } from '../soundbank.js';

export default function (app) {
  const { ws, docs } = app;
  /** Sound number -> NPCs that make it. npcsoundcountdata: { int32 npc, uint8 count }[], then all sound numbers */
  const npcsOf = () => {
    const p = 'value/npcsoundcountdata.dat';
    return !ws.has(p) ? new Map() : docs.memo('soundNpcs', [p], () => {
      const b = ws.read(p), n = b.readInt32LE(5), map = new Map();
      let at = 9 + n * 5;
      for (let i = 0; i < n; i++) for (let k = b[9 + i * 5 + 4]; k > 0 && at + 4 <= b.length; k--, at += 4) {
        const sound = b.readInt32LE(at);
        if (!map.has(sound)) map.set(sound, new Set());
        map.get(sound).add(b.readInt32LE(9 + i * 5));
      }
      return map;
    });
  };
  const id = q => { if (!/^\d+$/.test(q.id ?? '')) throw new UserError('id is missing'); return +q.id; };
  app.get('/api/effects', () => {
    if (!ws.has(INDEX) || !ws.has(DATA)) return { sounds: [], used: 0, capacity: CAPACITY };
    const npcs = npcsOf(), sounds = list(ws.read(INDEX)).map(s => ({ ...s, npcs: [...npcs.get(s.id) ?? []] }));
    return { sounds, used: sounds.reduce((n, s) => n + s.size, 0), capacity: CAPACITY };
  });
  app.get('/api/effect', ({ query }) => ({ type: 'audio/wav', data: toWav(ws.read(INDEX), ws.read(DATA), id(query)), etag: `${ws.version(INDEX)}-${ws.version(DATA)}-${query.id}` }));
  /** Body: a WAV file, or nothing to make the sound silent */
  app.post('/api/effect', ({ query, body }) => {
    const n = id(query), r = replace(ws.read(INDEX), ws.read(DATA), n, body().length ? body() : null);
    return { changed: ws.commit(`${body().length ? 'Replace' : 'Silence'} sound effect ${n}`, [{ path: INDEX, data: r.index }, { path: DATA, data: r.data }]) };
  });
}
