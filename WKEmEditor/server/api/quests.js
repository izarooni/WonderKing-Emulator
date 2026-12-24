// A quest as one thing, although it is spread over three files. Every POST here is one undo step.
import { UserError } from '../binary.js';
import { fieldsOf, readField, readRecord } from '../schema.js';
import { OFFER, describeTalk, isOffer, newTalk } from '../formats/quests.js';

const DEFS = 'value/SubSct2.dat', TALKS = 'value/SubSct1.dat', GIFTS = 'value/MissionGiftData.dat', FILES = [DEFS, TALKS, GIFTS];
const GOALS = ['title', 'level', 'minLevel', 'job', 'prerequisites', 'requiredItem', 'items', 'kills', 'deliverItem', 'choices', 'advancement'];
const REWARDS = ['zed', 'exp', 'skillPoints', 'rewards'];
const LIMITS = ['hitLimit', 'hours', 'minutes', 'seconds', 'waits', 'completeNpc'];
/** Which file has which value. The first one is what the game or the server goes by, the others repeat it */
const SHARED = [
  ...GOALS.filter(f => f !== 'choices').map(f => [f, ['definition', 'offer']]), ['choices', ['definition', 'offer', 'gift']],
  ...REWARDS.map(f => [f, ['offer', 'gift']]), ...LIMITS.map(f => [f, ['gift', 'offer']]), ['mission', ['offer', 'gift']], ['npc', ['definition', 'offer']],
];
const OWN = { description: 'definition', finishNpc: 'offer', map: 'offer' };
const SOURCES = { definition: 'Quest list', offer: 'Dialogue', gift: 'Reward file' };

export default function (app) {
  const { ws, docs } = app;
  const available = () => FILES.every(p => ws.has(p));
  const need = (v, name) => { if (!Number.isInteger(+v) || v === undefined || v === '') throw new UserError(`${name} is missing`); return +v; };

  /** Everything indexed by quest: { defs, offers, gifts: Map id -> { index, rec } }, talks: [{ index, rec, map, npc, offer, completes, during }] */
  const index = () => docs.memo('questIndex', FILES, () => {
    const byId = (path, at) => { const m = new Map(); if (ws.has(path)) docs.open(path).tables.records.forEach((rec, i) => { if (!m.has(rec.readUInt16LE(at))) m.set(rec.readUInt16LE(at), { index: i, rec }); }); return m; };
    const talks = !ws.has(TALKS) ? [] : docs.open(TALKS).tables.talks.map((rec, i) => {
      const u = o => rec.readUInt16LE(4 + o), offer = isOffer(rec);
      return { index: i, rec, map: rec.readUInt16LE(0), npc: rec.readUInt16LE(2), offer: offer ? u(5) : 0, completes: offer ? 0 : u(5), during: offer ? 0 : u(13) };
    });
    return { defs: byId(DEFS, 0), gifts: byId(GIFTS, 0), offers: new Map(talks.filter(t => t.offer).map(t => [t.offer, t])), talks };
  });
  const values = (path, table, rec) => { const doc = docs.open(path), t = docs.table(doc, table), ctx = { ...docs.ctx, doc }; return readRecord({ ...t, fields: fieldsOf(t, rec, ctx).filter(f => f.name !== 'pages') }, rec, ctx); };
  function parts(id) {
    const x = index(), d = x.defs.get(id), o = x.offers.get(id), g = x.gifts.get(id);
    const gift = g && values(GIFTS, 'records', g.rec);
    if (gift) gift.mission = gift.missions[0];
    return { definition: d && values(DEFS, 'records', d.rec), offer: o && values(TALKS, 'talks', o.rec), gift };
  }
  function differences(p) {
    const out = [];
    for (const [field, from] of SHARED) {
      const have = from.filter(s => p[s]);
      if (have.length > 1 && have.some(s => JSON.stringify(p[s][field]) !== JSON.stringify(p[have[0]][field]))) out.push({ field, values: have.map(s => ({ source: s, title: SOURCES[s], value: p[s][field] })) });
    }
    return out;
  }
  function problems(id, p, talks) {
    const out = [];
    if (!p.definition) out.push('It is missing in the quest list.');
    if (!p.offer) out.push('No NPC offers it.');
    if (!p.gift) out.push('It has no entry in the reward file.');
    if (!talks.some(t => t.completes === id)) out.push('No NPC completes it.');
    return out;
  }
  function merged(p) {
    const v = {};
    for (const [field, from] of SHARED) { const s = from.find(x => p[x]); if (s) v[field] = p[s][field]; }
    for (const [field, s] of Object.entries(OWN)) if (p[s]) v[field] = p[s][field];
    return v;
  }

  /** Descriptions of all values of a quest for the form, by name */
  const plain = ({ get, set, ...f }) => f;
  function questFields() {
    const out = {};
    for (const [path, table, rec] of [[DEFS, 'records'], [TALKS, 'talks', newTalk({ map: 0, npc: 0, kind: OFFER })], [GIFTS, 'records']]) {
      for (const f of fieldsOf(docs.formatOf(path).tables.find(t => t.id === table), rec, docs.ctx)) if (!f.hidden) out[f.name] ??= plain(f);
    }
    return out;
  }

  // ---- reading
  /** Quests an NPC takes part in: { starts, continues, completes: [{ id, title, map }] } */
  app.get('/api/npc-quests', ({ query }) => {
    const npc = need(query.npc, 'npc'), out = { starts: [], continues: [], completes: [] }, names = docs.names('quest');
    for (const t of index().talks) if (t.npc === npc) for (const [list, id] of [['starts', t.offer], ['continues', t.during], ['completes', t.completes]]) {
      if (id && !out[list].some(x => x.id === id && x.map === t.map)) out[list].push({ id, title: names[id] ?? '', map: t.map });
    }
    return out;
  });
  const overview = () => docs.memo('questOverview', FILES, () => {
    const x = index(), byQuest = new Map();
    for (const t of x.talks) if (t.completes) byQuest.set(t.completes, [...(byQuest.get(t.completes) ?? []), t]);
    return [...x.defs].map(([id, d]) => {
      const p = parts(id), end = byQuest.get(id) ?? [];
      return { id, index: d.index, title: p.definition.title, level: p.definition.level, npc: p.definition.npc, map: p.offer?.map ?? 0, problems: problems(id, p, end).length + differences(p).length };
    });
  });
  app.get('/api/quests', () => available() ? overview() : []);
  app.get('/api/quest', ({ query }) => {
    const id = need(query.id, 'id'), p = parts(id), x = index();
    if (!p.definition && !p.offer) throw new UserError(`There is no quest ${id}`, 404);
    const talks = x.talks.filter(t => t.offer === id || t.completes === id || t.during === id);
    return {
      id, index: x.defs.get(id)?.index, values: merged(p), differences: differences(p), problems: problems(id, p, talks), fields: questFields(),
      talks: talks.map(t => ({ index: t.index, map: t.map, npc: t.npc, kind: t.offer ? 'offer' : t.completes === id ? 'completes' : 'during' })),
      neededBy: [...x.defs].filter(([, d]) => [0, 1, 2, 3, 4].some(i => d.rec.readUInt16LE(676 + i * 2) === id)).map(([q]) => q),
    };
  });
  /** Places with dialogues: [{ map, npc, talks, quests }] */
  app.get('/api/dialogue-places', () => {
    const out = new Map();
    for (const t of index().talks) {
      const k = `${t.map}:${t.npc}`;
      if (!out.has(k)) out.set(k, { map: t.map, npc: t.npc, talks: 0, quests: 0 });
      out.get(k).talks++;
      if (t.offer) out.get(k).quests++;
    }
    return [...out.values()];
  });
  /** All talks of an NPC on a map, with fields, values and pages */
  app.get('/api/dialogue', ({ query }) => {
    const map = need(query.map, 'map'), npc = need(query.npc, 'npc');
    const doc = ws.has(TALKS) && docs.open(TALKS), table = doc && docs.table(doc, 'talks'), ctx = { ...docs.ctx, doc };
    return {
      map, npc, fields: table ? table.fields(newTalk({ map, npc }), ctx).filter(f => !f.hidden && f.name !== 'map' && f.name !== 'npc').map(plain) : [],
      talks: index().talks.filter(t => t.map === map && t.npc === npc).map(t => ({
        index: t.index, offer: t.offer, title: describeTalk(t.rec, docs.ctx.name), values: Object.fromEntries(table.fields(t.rec, ctx).map(f => [f.name, readField(f, t.rec)])),
      })),
    };
  });

  // ---- changing
  const run = (ops, label) => docs.edit(FILES.map(path => ({ path, ops: ops[path] ?? [] })).filter(b => b.ops.length), label);
  const pickValues = (v, source) => {
    const out = {};
    for (const [field, from] of SHARED) if (from.includes(source) && v[field] !== undefined) out[field] = v[field];
    for (const [field, s] of Object.entries(OWN)) if (s === source && v[field] !== undefined) out[field] = v[field];
    if (source === 'gift' && 'mission' in out) { out['missions.0'] = out.mission; delete out.mission; }
    return out;
  };
  const freeId = (x, taken = new Set()) => { for (let i = 1; i < 65536; i++) if (!x.defs.has(i) && !x.gifts.has(i) && !x.offers.has(i) && !taken.has(i)) return i; throw new UserError('There is no free quest id'); };
  const offerRecord = (map, npc, id) => {
    const r = newTalk({ map, npc, kind: OFFER, answers: [{ action: 2, page: 0, text: '1' }, { action: 4, page: 0, text: '2' }] });
    r.writeUInt16LE(id, 4 + 5);
    return r.toString('hex');
  };
  /** Puts talks behind those the same NPC already has, because the game shows the first one that fits. gone: indexes to remove. Call it after all other operations */
  function place(ops, x, add, gone = []) {
    const places = new Map(), left = x.talks.filter(t => !gone.includes(t.index));
    for (const a of add) {
      const last = left.findLastIndex(t => t.map === a.map && t.npc === a.npc), map = left.findLastIndex(t => t.map === a.map), at = last >= 0 ? last + 1 : map >= 0 ? map + 1 : left.length;
      places.set(at, [...(places.get(at) ?? []), a.record]);
    }
    if (gone.length) ops[TALKS].push({ op: 'delete', table: 'talks', indexes: gone });
    // beginning with the last so that positions stay valid
    for (const [at, records] of [...places].sort((a, b) => b[0] - a[0])) ops[TALKS].push({ op: 'insert', table: 'talks', index: at, records });
  }

  /**
   * { id, values, all, label }. Writes values to every file that has them. all: writes everything, which also repairs
   * differences and adds missing records. values.id gives the quest another id everywhere. map and npc are where the quest
   * starts, finishMap and finishNpc where it's completed; the talks move along.
   */
  app.post('/api/quest', ({ json }) => {
    const { id, values: given = {}, all, label } = json(), x = index(), p = parts(id);
    if (!p.definition && !p.offer) throw new UserError(`There is no quest ${id}`, 404);
    const known = new Set([...SHARED.map(s => s[0]), ...Object.keys(OWN), 'id', 'finishMap']);
    for (const k of Object.keys(given)) if (!known.has(k)) throw new UserError(`unknown value ${k}`);
    const full = { ...merged(p), ...given }, v = all ? full : given;
    const newId = given.id === undefined ? id : need(given.id, 'id');
    if (newId !== id && (newId < 1 || newId > 65535 || x.defs.has(newId) || x.gifts.has(newId) || x.offers.has(newId))) throw new UserError(`The id ${newId} is already used or not possible`);
    const ops = { [DEFS]: [], [TALKS]: [], [GIFTS]: [] }, renamed = newId !== id;
    const set = (path, table, i, vals) => { if (Object.keys(vals).length) ops[path].push({ op: 'set', table, index: i, values: vals }); };

    const d = pickValues(p.definition ? v : full, 'definition');
    if (p.definition) set(DEFS, 'records', x.defs.get(id).index, { ...d, ...(renamed && { id: newId }) });
    else ops[DEFS].push({ op: 'insert', table: 'records', records: [{ values: { ...d, id: newId } }] });

    // talks which stay where they are are changed, the others are taken out and added at their new place
    const add = [], gone = [];
    const talk = (t, vals) => {
      const map = vals.map ?? t.map, npc = vals.npc ?? t.npc;
      if (map === t.map && npc === t.npc) return set(TALKS, 'talks', t.index, vals);
      gone.push(t.index);
      add.push({ map, npc, record: { hex: t.rec.toString('hex'), values: vals } });
    };
    const o = pickValues(p.offer ? v : full, 'offer');
    if (p.offer) talk(x.offers.get(id), { ...o, ...(renamed && { quest: newId }) });
    else if (given.map !== undefined && full.npc !== undefined) add.push({ map: given.map, npc: full.npc, record: { hex: offerRecord(given.map, full.npc, newId), values: o } });
    else if (all) throw new UserError('No NPC offers this quest. Choose the map and NPC where it starts first');

    const g = pickValues(p.gift ? v : full, 'gift');
    if (p.gift) set(GIFTS, 'records', x.gifts.get(id).index, { ...g, ...(renamed && { quest: newId }) });
    else if (all || Object.keys(pickValues(given, 'gift')).length || renamed) ops[GIFTS].push({ op: 'insert', table: 'records', records: [{ values: { ...g, quest: newId } }] });

    const ends = x.talks.filter(t => t.completes === id).length;
    for (const t of x.talks) {
      if (t.completes !== id && t.during !== id) continue;
      const c = {};
      if (renamed) { if (t.completes === id) c.completes = newId; if (t.during === id) c.during = newId; }
      // talks at the old place move to the new one
      const from = t.completes === id ? (ends === 1 || t.npc === p.offer?.finishNpc) && [given.finishMap, given.finishNpc] : p.offer && t.map === p.offer.map && t.npc === p.offer.npc && [given.map, given.npc];
      if (from) { if (from[0] !== undefined) c.map = from[0]; if (from[1] !== undefined) c.npc = from[1]; }
      talk(t, c);
    }
    if (renamed) for (const [path, table, list] of [[DEFS, 'records', x.defs], [TALKS, 'talks', x.offers]]) for (const [q, r] of list) {
      const before = values(path, table, r.rec).prerequisites;
      if (q !== id && before.includes(id)) set(path, table, r.index, { prerequisites: before.map(n => n === id ? newId : n) });
    }
    place(ops, x, add, gone);
    const r = run(ops, label || `Change ${full.title || `quest ${id}`}`);
    return { ...r, id: newId };
  });

  /**
   * { quests: [{ from, title, map, npc, finishMap, finishNpc }] }. A new quest: definition, offer, talks and rewards. from copies an
   * existing one with its talks. Without finishMap and finishNpc it is completed where it starts. Returns { ids }
   */
  app.post('/api/quest-add', ({ json }) => {
    const { quests } = json(), x = index(), ops = { [DEFS]: [], [TALKS]: [], [GIFTS]: [] }, taken = new Set(), add = [], names = [];
    if (!Array.isArray(quests) || !quests.length) throw new UserError('quests is missing');
    for (const q of quests) {
      const id = freeId(x, taken);
      taken.add(id);
      if (q.from !== undefined) {
        const d = x.defs.get(q.from), o = x.offers.get(q.from), g = x.gifts.get(q.from);
        if (!d || !o) throw new UserError(`Quest ${q.from} no longer exists or no NPC offers it, so it can't be copied`);
        const full = parts(q.from), title = q.title ?? full.definition.title, map = q.map ?? o.map, npc = q.npc ?? o.npc;
        names.push(title);
        ops[DEFS].push({ op: 'insert', table: 'records', records: [{ hex: d.rec.toString('hex'), values: { id, title, npc } }] });
        ops[GIFTS].push({ op: 'insert', table: 'records', records: [g ? { hex: g.rec.toString('hex'), values: { quest: id } } : { values: { ...pickValues(merged(full), 'gift'), quest: id } }] });
        for (const t of x.talks) {
          const c = {};
          if (t.offer === q.from) Object.assign(c, { quest: id, title, map, npc, ...(q.finishNpc !== undefined && { finishNpc: q.finishNpc }) });
          else if (t.completes === q.from || t.during === q.from) {
            if (t.completes === q.from) c.completes = id;
            if (t.during === q.from) c.during = id;
            if (t.completes === q.from) { if (q.finishMap !== undefined) c.map = q.finishMap; if (q.finishNpc !== undefined) c.npc = q.finishNpc; }
            else if (t.map === o.map && t.npc === o.npc) Object.assign(c, { map, npc });
          } else continue;
          add.push({ map: c.map ?? t.map, npc: c.npc ?? t.npc, record: { hex: t.rec.toString('hex'), values: c } });
        }
      } else {
        const map = need(q.map, 'map'), npc = need(q.npc, 'npc'), finishMap = q.finishMap ?? map, finishNpc = q.finishNpc ?? npc, title = q.title || `Quest ${id}`;
        names.push(title);
        const v = { title, level: 1, minLevel: 1 };
        ops[DEFS].push({ op: 'insert', table: 'records', records: [{ values: { ...v, id, npc } }] });
        ops[GIFTS].push({ op: 'insert', table: 'records', records: [{ values: { quest: id } }] });
        const talk = (m, n, answers, vals) => add.push({ map: m, npc: n, record: { hex: newTalk({ map: m, npc: n, answers }).toString('hex'), values: vals } });
        add.push({ map, npc, record: { hex: offerRecord(map, npc, id), values: { ...v, finishNpc, pages: [{ number: 1, lines: [{ text: 'Can you help me?' }], answers: [{ action: 2, page: 0, text: '1' }, { action: 4, page: 0, text: '2' }] }] } } });
        talk(map, npc, undefined, { during: id, pages: [{ number: 1, lines: [{ text: 'You aren\'t done yet.' }], answers: [{ action: 4, page: 0, text: '2' }] }] });
        talk(finishMap, finishNpc, undefined, { completes: id, pages: [{ number: 1, lines: [{ text: 'Thank you!' }], answers: [{ action: 2, page: 0, text: '1' }, { action: 4, page: 0, text: '2' }] }] });
      }
    }
    place(ops, x, add);
    run(ops, quests.some(q => q.from !== undefined) ? `Copy ${names.length === 1 ? names[0] : `${names.length} quests`}` : `Add ${names.length === 1 ? names[0] : `${names.length} quests`}`);
    return { ids: [...taken] };
  });

  /** { ids }. Removes the quests with their talks and rewards, and as a condition of other quests */
  app.post('/api/quest-delete', ({ json }) => {
    const x = index(), ids = new Set((json().ids ?? []).map(Number)), ops = { [DEFS]: [], [TALKS]: [], [GIFTS]: [] };
    if (!ids.size) throw new UserError('ids is missing');
    const title = ids.size === 1 ? docs.name('quest', [...ids][0]) || `quest ${[...ids][0]}` : `${ids.size} quests`;
    for (const [path, table, list] of [[DEFS, 'records', x.defs], [TALKS, 'talks', x.offers]]) for (const [q, r] of list) {
      if (ids.has(q)) continue;
      const before = values(path, table, r.rec).prerequisites, left = before.filter(n => !ids.has(n));
      if (left.length !== before.length) ops[path].push({ op: 'set', table, index: r.index, values: { prerequisites: [...left, 0, 0, 0, 0, 0].slice(0, 5) } });
    }
    const gone = (path, table, indexes) => { if (indexes.length) ops[path].push({ op: 'delete', table, indexes }); };
    gone(DEFS, 'records', [...x.defs].filter(([q]) => ids.has(q)).map(([, r]) => r.index));
    gone(GIFTS, 'records', [...x.gifts].filter(([q]) => ids.has(q)).map(([, r]) => r.index));
    gone(TALKS, 'talks', x.talks.filter(t => ids.has(t.offer) || ids.has(t.completes) || ids.has(t.during)).map(t => t.index));
    return run(ops, `Delete ${title}`);
  });
}
