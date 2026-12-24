// All files the editor knows, with staged changes, undo, saving with backups and deploying to the game.
//
// Paths start with the root they belong to:
//   value/    the server's value folder. Saving writes there.
//   picdata/  sound/  client/   files of the game folder (client/ is its top level). They are never written on save:
//             changed ones go to work/overlay and only deploy() copies them to the game.
import fs from 'node:fs';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { UserError, xorCopy } from './binary.js';
import { SUM_FILES, withSumHeads } from './formats/misc-checks.js';

const CLIENT_FILES = /^(SubSct[34]|MiniMapInfo)\.dat$/i;
const VALUE_IN_CLIENT_ROOT = /^SubSct[12]\.dat$/i;
const HIDDEN = /(^|\/)(\.gitkeep|Thumbs\.db|ID_SAVE\.ini)$|\.(exe|rar)$/i;
const ROOTS = ['value', 'picdata', 'sound', 'client'];
const UNDO_LIMIT = 300;
const CACHE_LIMIT = 256 * 1024 * 1024;

const plainList = JSON.parse(fs.readFileSync(new URL('./data/client-plain.json', import.meta.url), 'utf8'));
const plainFiles = new Set(plainList.map(x => x.toLowerCase()));
const family = p => p.toLowerCase().replace(/\d+/g, '#');
const plainFamilies = new Set(plainList.map(family));

/** Whether the game has this file XOR 0xC5. client-plain.json has the exceptions, new files are like the others of their family */
function gameEncoded(p) {
  if (!p.startsWith('value/')) return false;
  const rel = p.slice(6).toLowerCase();
  if (VALUE_IN_CLIENT_ROOT.test(rel) || rel === 'npcdatah.dat') return false;
  return /^warp_\d+\.dat$/.test(rel) || !plainFiles.has(rel) && !plainFamilies.has(family(rel));
}
/** Files which can still be encoded in a decrypted value folder, for example warp_10.dat */
const leftEncoded = (p, b) => /^value\/npcdataH\.dat$/i.test(p) && b[0] === (0xCC ^ 0xC5)
  || /^value\/warp_\d+\.dat$/i.test(p) && b.length > 4 && b[1] === 0xC5 && b[2] === 0xC5 && b[3] === 0xC5;

/** Whether a value folder has the original files of the game. The byte at 4 is a small version number, or that XOR 0xC5 */
export function isEncrypted(valueDir) {
  const found = { true: [], false: [] };
  for (const name of ['item', 'magic', 'map', 'npcstat', 'shop', 'characterstat'].map(x => `base${x}data.dat`)) {
    const file = path.join(valueDir, name);
    if (!fs.existsSync(file)) continue;
    const head = Buffer.alloc(5), fd = fs.openSync(file, 'r');
    try { fs.readSync(fd, head, 0, 5, 0); } finally { fs.closeSync(fd); }
    found[head[4] > 127].push(name);
  }
  if (found.true.length && found.false.length) {
    throw new UserError(`${valueDir} has encrypted files (${found.true.join(', ')}) and decrypted ones (${found.false.join(', ')}). All must be the same.`);
  }
  return found.true.length > 0;
}

export class Workspace extends EventEmitter {
  constructor(cfg) {
    super();
    this.cfg = cfg;
    this.encrypted = isEncrypted(cfg.valueDir);
    this.overlayDir = path.join(cfg.workDir, 'overlay');
    this.backupDir = path.join(cfg.workDir, 'backup');
    this.files = new Map();   // lower case path -> { path, size, mtime, overlay }
    this.staged = new Map();  // lower case path -> Buffer, or null for a deleted file
    this.cache = new Map();
    this.cacheSize = 0;
    this.versions = new Map();
    this.undoStack = [];
    this.redoStack = [];
    this.revision = 0;
    this.scan();
  }

  // ---- files
  /** Whether the bytes b of a file on the disk are XOR 0xC5 */
  storedEncoded(p, b) { return this.encrypted ? gameEncoded(p) : leftEncoded(p, b); }
  scan() {
    this.files.clear();
    const walk = (dir, prefix, filter, overlay) => {
      let entries;
      try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return; }
      for (const e of entries) {
        const rel = prefix + e.name;
        if (e.isDirectory()) { if (!filter) walk(path.join(dir, e.name), rel + '/', filter, overlay); continue; }
        if (HIDDEN.test(rel) || filter && !filter.test(e.name)) continue;
        const st = fs.statSync(path.join(dir, e.name));
        this.files.set(rel.toLowerCase(), { path: rel, size: st.size, mtime: st.mtimeMs, overlay });
      }
    };
    walk(this.cfg.valueDir, 'value/');
    walk(this.cfg.clientDir, 'client/', CLIENT_FILES);
    for (const r of ['picdata', 'sound']) walk(path.join(this.cfg.clientDir, r), r + '/');
    for (const r of ['client', 'picdata', 'sound']) walk(path.join(this.overlayDir, r), r + '/', null, true);
  }

  /** Throws unless the path is inside one of the roots */
  check(p) {
    if (typeof p !== 'string' || !p) throw new UserError('no path given');
    const parts = p.split('/');
    if (!ROOTS.includes(parts[0]) || parts.length < 2) throw new UserError(`${p} is not in ${ROOTS.join(', ')}`);
    if (parts.some(x => !x || /^\.+$/.test(x) || /[\\:*?"<>|\x00-\x1f]/.test(x) || /[. ]$/.test(x))) throw new UserError(`invalid path ${p}`);
    return this.files.get(p.toLowerCase())?.path ?? p;
  }
  diskPath(p) {
    const [root, ...rest] = p.split('/');
    if (root === 'value') return path.join(this.cfg.valueDir, ...rest);
    if (this.files.get(p.toLowerCase())?.overlay) return path.join(this.overlayDir, p);
    return root === 'client' ? path.join(this.cfg.clientDir, ...rest) : path.join(this.cfg.clientDir, p);
  }
  has(p) {
    const k = p.toLowerCase();
    return this.staged.has(k) ? this.staged.get(k) !== null : this.files.has(k);
  }
  /** Every existing file: { path, size, mtime, dirty } */
  list() {
    const out = [];
    for (const [k, f] of this.files) {
      const s = this.staged.get(k);
      if (s === null) continue;
      out.push({ path: f.path, size: s ? s.length : f.size, mtime: f.mtime, dirty: !!s });
    }
    for (const [k, s] of this.staged) if (s && !this.files.has(k)) out.push({ path: this.names?.get(k) ?? k, size: s.length, mtime: 0, dirty: true });
    return out.sort((a, b) => a.path.localeCompare(b.path, 'en', { numeric: true }));
  }
  /** Changes whenever the content changes */
  version(p) { return this.versions.get(p.toLowerCase()) ?? this.files.get(p.toLowerCase())?.mtime ?? 0; }

  /** Current content including staged changes. Never modify the returned buffer. */
  read(p) {
    p = this.check(p);
    const k = p.toLowerCase();
    if (this.staged.has(k)) {
      const b = this.staged.get(k);
      if (!b) throw new UserError(`${p} was deleted`, 404);
      return b;
    }
    if (!this.files.has(k)) throw new UserError(`${p} doesn't exist`, 404);
    return this.readDisk(p);
  }
  readDisk(p) {
    const k = p.toLowerCase();
    let b = this.cache.get(k);
    if (b) { this.cache.delete(k); this.cache.set(k, b); return b; }
    b = fs.readFileSync(this.diskPath(p));
    if (this.storedEncoded(p, b)) b = xorCopy(b);
    this.cache.set(k, b);
    this.cacheSize += b.length;
    for (const [ok, ob] of this.cache) {
      if (this.cacheSize <= CACHE_LIMIT || ok === k) break;
      this.cache.delete(ok);
      this.cacheSize -= ob.length;
    }
    return b;
  }

  // ---- changes
  /** changes: [{ path, data: Buffer | null }]. One undo step. */
  commit(label, changes) {
    const entry = { label, patches: [] };
    for (const { path: raw, data } of withSumHeads(this, changes)) {
      const p = this.check(raw);
      const before = this.has(p) ? this.read(p) : null;
      if (before === null && data === null) continue;
      if (before && data && before.equals(data)) continue;
      entry.patches.push(diff(p, before, data));
      this.stage(p, data);
    }
    if (!entry.patches.length) return false;
    this.undoStack.push(entry);
    if (this.undoStack.length > UNDO_LIMIT) this.undoStack.shift();
    this.redoStack.length = 0;
    this.changed(entry);
    return true;
  }
  stage(p, data) {
    const k = p.toLowerCase();
    (this.names ??= new Map()).set(k, p);
    const clean = this.files.has(k) ? this.readDisk(p) : null;
    if (clean === data || clean && data && clean.equals(data)) this.staged.delete(k);
    else this.staged.set(k, data);
    this.versions.set(k, `r${++this.revision}`);
  }
  changed(entry) { this.emit('change', entry ? entry.patches.map(x => x.path) : []); }
  undo() { return this.step(this.undoStack, this.redoStack, false); }
  redo() { return this.step(this.redoStack, this.undoStack, true); }
  step(from, to, forward) {
    const entry = from.pop();
    if (!entry) return null;
    const patches = forward ? entry.patches : [...entry.patches].reverse();
    for (const x of patches) this.stage(x.path, apply(x, this.has(x.path) ? this.read(x.path) : null, forward));
    to.push(entry);
    this.changed(entry);
    return { label: entry.label, paths: entry.patches.map(x => x.path) };
  }
  /** Drops the staged changes of these files, as an undoable step */
  revert(paths) {
    return this.commit(paths.length === 1 ? `Revert ${paths[0]}` : `Revert ${paths.length} files`, paths.map(raw => {
      const p = this.names?.get(raw.toLowerCase()) ?? this.check(raw);
      return { path: p, data: this.files.has(p.toLowerCase()) ? this.readDisk(p) : null };
    }));
  }
  status() {
    return {
      revision: this.revision,
      dirty: [...this.staged].map(([k, b]) => ({ path: this.names.get(k), state: !b ? 'deleted' : this.files.has(k) ? 'changed' : 'new' })),
      undo: this.undoStack.at(-1)?.label ?? null,
      redo: this.redoStack.at(-1)?.label ?? null,
    };
  }

  // ---- saving
  backup(kind, p, file) {
    if (!fs.existsSync(file)) return;
    const original = path.join(this.backupDir, kind, 'original', p);
    if (!fs.existsSync(original)) copy(file, original); // the very first version is kept forever
    copy(file, path.join(this.backupDir, kind, this.stamp, p));
  }
  /** Writes all staged changes. value/ files to the value folder, the others to the overlay. */
  save() {
    if (this.cfg.dry) throw new UserError('The editor was started with --dry, nothing is saved', 403);
    this.stamp = stamp();
    const saved = [];
    for (const [k, data] of [...this.staged]) {
      const p = this.names.get(k), value = p.startsWith('value/');
      const target = value ? this.diskPath(p) : path.join(this.overlayDir, p);
      this.backup('saved', p, target);
      if (data) {
        // in a decrypted folder new files are stored decoded; a file which was encoded stays so
        const encoded = this.encrypted ? gameEncoded(p) : value && fs.existsSync(target) && leftEncoded(p, fs.readFileSync(target));
        writeAtomic(target, encoded ? xorCopy(data) : data);
      } else {
        fs.rmSync(target, { force: true });
        if (!value) this.recordDeletion(p);
      }
      const old = this.cache.get(k);
      if (old) { this.cache.delete(k); this.cacheSize -= old.length; }
      this.staged.delete(k);
      saved.push(p);
    }
    this.scan();
    for (const p of this.deletions()) if (!this.files.get(p.toLowerCase())?.overlay) this.files.delete(p.toLowerCase());
    this.emit('saved', saved);
    return saved;
  }
  deletions() {
    try { return JSON.parse(fs.readFileSync(path.join(this.cfg.workDir, 'deleted.json'), 'utf8')); } catch { return []; }
  }
  recordDeletion(p) {
    writeAtomic(path.join(this.cfg.workDir, 'deleted.json'), Buffer.from(JSON.stringify([...new Set([...this.deletions(), p])], null, 1)));
  }

  // ---- deploying to the game folder
  clientPath(p) {
    const [root, ...rest] = p.split('/');
    if (root === 'client' || root === 'value' && VALUE_IN_CLIENT_ROOT.test(rest.join('/'))) return path.join(this.cfg.clientDir, ...rest);
    return path.join(this.cfg.clientDir, p);
  }
  clientBytes(p) {
    const raw = fs.readFileSync(this.diskPath(p));
    return this.storedEncoded(p, raw) === gameEncoded(p) ? raw : xorCopy(raw);
  }
  /** What deploy() would write: [{ path, state: 'new'|'changed'|'deleted' }] */
  deployPlan() {
    const plan = [];
    for (const f of this.files.values()) {
      if (!f.path.startsWith('value/') && !f.overlay) continue;
      const target = this.clientPath(f.path);
      if (!fs.existsSync(target)) plan.push({ path: f.path, state: 'new' });
      else if (fs.statSync(target).size !== f.size || !fs.readFileSync(target).equals(this.clientBytes(f.path))) plan.push({ path: f.path, state: 'changed' });
    }
    for (const p of this.deletions()) {
      if (!this.files.has(p.toLowerCase()) && fs.existsSync(this.clientPath(p))) plan.push({ path: p, state: 'deleted' });
    }
    return plan;
  }
  deploy(paths) {
    if (this.cfg.dry) throw new UserError('The editor was started with --dry, nothing is deployed', 403);
    const wanted = paths && new Set(paths);
    // the game deletes a Sum file which doesn't fit its H file, so they only go together
    if (wanted) for (const { sum, head } of SUM_FILES) if (wanted.has(sum) || wanted.has(head)) wanted.add(sum).add(head);
    const plan = this.deployPlan().filter(x => !wanted || wanted.has(x.path));
    this.stamp = stamp();
    for (const { path: p, state } of plan) {
      const target = this.clientPath(p);
      this.backup('game', p, target);
      if (state === 'deleted') fs.rmSync(target, { force: true });
      else writeAtomic(target, this.clientBytes(p));
    }
    return plan;
  }
}

const stamp = () => new Date().toISOString().replace(/[:.]/g, '-').replace('T', '_').slice(0, 19);
function copy(from, to) { fs.mkdirSync(path.dirname(to), { recursive: true }); fs.copyFileSync(from, to); }
function writeAtomic(file, data) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const tmp = `${file}.wkedit-tmp`;
  fs.writeFileSync(tmp, data);
  try { fs.renameSync(tmp, file); }
  catch (e) { fs.rmSync(tmp, { force: true }); throw new UserError(`Can't write ${file} (${e.code}). Close the game or server if it is running.`, 500); }
}

/** Only the part that differs is kept, some files have 40 MB */
function diff(p, a, b) {
  if (!a || !b) return { path: p, before: a, after: b, whole: true };
  const n = Math.min(a.length, b.length);
  let s = 0;
  for (const step of [65536, 256, 1]) while (s + step <= n && a.compare(b, s, s + step, s, s + step) === 0) s += step;
  let e = 0;
  for (const step of [65536, 256, 1]) {
    while (e + step <= n - s && a.compare(b, b.length - e - step, b.length - e, a.length - e - step, a.length - e) === 0) e += step;
  }
  const patch = { path: p, offset: s, before: Buffer.from(a.subarray(s, a.length - e)), after: Buffer.from(b.subarray(s, b.length - e)) };
  // the checksum in front makes nearly every patch start at 0, so it is kept apart
  if (s < 4 && n > 8 && patch.before.length > 4096) {
    const rest = diff(p, a.subarray(4), b.subarray(4));
    return { path: p, head: [Buffer.from(a.subarray(0, 4)), Buffer.from(b.subarray(0, 4))], rest };
  }
  return patch;
}
function apply(x, cur, forward) {
  if (x.whole) return forward ? x.after : x.before;
  if (x.head) return Buffer.concat([x.head[forward ? 1 : 0], apply(x.rest, cur.subarray(4), forward)]);
  const [from, to] = forward ? [x.before, x.after] : [x.after, x.before];
  return Buffer.concat([cur.subarray(0, x.offset), to, cur.subarray(x.offset + from.length)]);
}
