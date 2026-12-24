// Requests, the change event and names of ids.
export const events = new EventTarget();
export const on = (type, fn) => { const f = e => fn(e.detail); events.addEventListener(type, f); return () => events.removeEventListener(type, f); };
export const emit = (type, detail) => events.dispatchEvent(new CustomEvent(type, { detail }));

export const qs = params => new URLSearchParams(Object.entries(params).filter(([, v]) => v !== undefined && v !== null)).toString();

async function request(url, opts) {
  let r;
  try { r = await fetch(url, opts); } catch { throw new Error('The editor server doesn\'t answer. Is it still running?'); }
  if (!r.ok) throw new Error((await r.json().catch(() => null))?.error ?? `${r.status} ${r.statusText}`);
  return r.headers.get('content-type')?.startsWith('application/json') ? r.json() : r.arrayBuffer();
}
/** GET /api/<route> */
export const get = (route, params) => request(`/api/${route}${params ? `?${qs(params)}` : ''}`);
/** POST /api/<route>. body: object for JSON, or bytes. Emits 'change' afterwards. */
export async function post(route, body = {}, params) {
  const bytes = body instanceof ArrayBuffer || ArrayBuffer.isView(body) || body instanceof Blob;
  const out = await request(`/api/${route}${params ? `?${qs(params)}` : ''}`, {
    method: 'POST', headers: { 'X-WKEM': '1', ...(!bytes && { 'Content-Type': 'application/json' }) }, body: bytes ? body : JSON.stringify(body),
  });
  await changed();
  return out;
}

/** Staged changes; .dirty is [{ path, state }]. Views redraw on('change', status => ...) */
export let status = { revision: 0, dirty: [], undo: null, redo: null };
async function changed() {
  const next = await get('status');
  const moved = next.revision !== status.revision || next.dirty.length !== status.dirty.length;
  status = next;
  if (moved) { await loadNames(); emit('change', status); }
}
export const refresh = changed;
export const isDirty = path => status.dirty.some(x => x.path.toLowerCase() === path.toLowerCase());

/** One undo step. ops: see FORMATS.md. Returns the indexes of inserted records. */
export async function edit(path, ops, label) { return (await post('edit', { path, ops: [ops].flat(), label })).results[0].inserted ?? []; }
/** Several files in one undo step: [{ path, ops }] */
export const editMany = (batch, label) => post('edit', { batch, label });
export const setValues = (path, table, index, values, label) => edit(path, { op: 'set', table, index, values }, label);

export const picUrl = (path, extra) => `/api/pic?${qs({ path, v: isDirty(path) ? status.revision : undefined, ...extra })}`;

let names = {};
export async function loadNames() { names = await get('names'); }
/** Name of an id. type: map, npc, item, skill, quest, pet */
export const nameOf = (type, id) => names[type]?.[id] ?? '';
/** [[id, name]] of a type */
export const allNames = type => Object.entries(names[type] ?? {}).map(([id, n]) => [+id, n]);

// The page which shows an id. Views register theirs: routes.item = id => `#/items/${id}`
export const routes = {};
export const linkTo = (type, id) => routes[type]?.(id) ?? null;
