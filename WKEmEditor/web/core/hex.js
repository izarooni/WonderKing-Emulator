// Hex editor for any file. Overwrites while typing; insert, cut, copy, paste and delete change the length.
import { get, on, post } from './api.js';
import { attempt, clear, h, menu, prompt, toast } from './ui.js';

const PAGE = 1 << 20, ROW = 20, PER = 16, CHUNK = 4096;
const hex2 = v => v.toString(16).padStart(2, '0').toUpperCase();
const latin = new TextDecoder('windows-1252');

export function hexEditor(path) {
  let size = 0, page = 0, cur = 0, end = 0, half = null, sum = false, chunks = new Map(), loading = new Set(), drag = false;
  const inner = h('div', { style: { position: 'relative', width: 'max-content', minWidth: '100%' } });
  const body = h('div.body.mono', { style: { fontSize: '13px' }, onscroll: () => draw() }, inner);
  const place = h('span.mono'), info = h('div.row', { style: { gap: '4px 16px', padding: '6px 10px', borderTop: '1px solid var(--line)', minHeight: '34px' } });
  const keep = h('input', { type: 'checkbox', checked: true });
  const sumState = h('span'), pages = h('span.row');
  const find = h('input', { type: 'search', placeholder: 'Find text, or hex like 0A FF', 'aria-label': 'Find', style: { width: '210px' }, onkeydown: e => { if (e.key === 'Enter') { e.preventDefault(); attempt(search); } } });
  const root = h('div.grid', { tabIndex: 0, onkeydown: key, onpaste: () => {} },
    h('div.bar', {}, find, h('button', { type: 'button', onclick: () => attempt(search) }, 'Find next'),
      h('button', { type: 'button', onclick: () => attempt(async () => { const v = await prompt('Go to offset', '', { hint: 'Decimal, or hex with 0x in front' }); if (v?.trim() && Number.isFinite(+v)) go(+v); }) }, 'Go to…'),
      h('span.spacer'), sumState, h('label.row', { title: 'The first four bytes of most files are the sum of all others' }, keep, 'Keep the checksum correct')),
    body, info);
  const lo = () => Math.min(cur, end), hi = () => Math.max(cur, end);

  function byte(i) {
    const n = Math.floor(i / CHUNK), c = chunks.get(n);
    if (c) return c[i - n * CHUNK];
    if (!loading.has(n)) {
      loading.add(n);
      const mine = chunks;
      get('hex', { path, offset: n * CHUNK, length: CHUNK }).then(r => {
        if (mine !== chunks) return;
        chunks.set(n, Uint8Array.from({ length: r.hex.length / 2 }, (_, k) => parseInt(r.hex.substr(k * 2, 2), 16)));
        if (chunks.size > 200) chunks.delete(chunks.keys().next().value);
        draw();
      }).catch(() => {}).finally(() => loading.delete(n));
    }
    return undefined;
  }
  async function load() {
    const r = await get('hex', { path, offset: 0, length: 1 });
    size = r.size; sum = r.checksum; chunks = new Map(); loading = new Set();
    cur = Math.min(cur, size); end = Math.min(end, size);
    page = Math.min(page, Math.floor(Math.max(0, size - 1) / PAGE));
    clear(sumState, h(sum ? 'span.ok' : 'span.muted', {}, sum ? 'Checksum correct' : 'No valid checksum'), !sum && size > 4 && h('button.quiet', { type: 'button', onclick: () => attempt(() => post('checksum', { path })) }, 'Correct it'));
    layout();
  }
  function layout() {
    const rows = Math.ceil((Math.min(size, (page + 1) * PAGE) - page * PAGE + 1) / PER);
    inner.style.height = `${rows * ROW}px`;
    const n = Math.ceil(size / PAGE);
    clear(pages, n > 1 && [h('button.quiet', { type: 'button', disabled: !page, onclick: () => go((page - 1) * PAGE) }, '‹'), `Part ${page + 1} of ${n}`, h('button.quiet', { type: 'button', disabled: page >= n - 1, onclick: () => go((page + 1) * PAGE) }, '›')]);
    draw();
  }
  function draw() {
    const start = page * PAGE, stop = Math.min(size, start + PAGE);
    const from = Math.max(0, Math.floor(body.scrollTop / ROW) - 4), to = Math.min(Math.ceil((stop - start + 1) / PER), from + Math.ceil((body.clientHeight || 500) / ROW) + 8);
    const out = [];
    for (let r = from; r < to; r++) {
      const at = start + r * PER, hexes = [], text = [];
      for (let i = at; i < at + PER; i++) {
        const v = i < stop ? byte(i) : null, inSel = i >= lo() && i <= hi(), style = { background: inSel ? 'var(--accent-bg)' : '', outline: i === cur ? '1px solid var(--accent)' : '' };
        if (i > stop) continue;
        hexes.push(h('span', { dataset: { i }, style: { ...style, display: 'inline-block', width: '24px', textAlign: 'center', marginLeft: i % PER === 8 ? '8px' : '0', color: v === 0 ? 'var(--muted)' : '' } }, i === stop ? '·' : v === undefined ? '  ' : i === cur && half !== null ? `${half.toString(16).toUpperCase()}_` : hex2(v)));
        if (i < stop) text.push(h('span', { dataset: { i }, style }, v === undefined || v < 32 || v === 127 ? '·' : latin.decode(Uint8Array.of(v))));
      }
      out.push(h('div', { style: { position: 'absolute', top: `${r * ROW}px`, height: `${ROW}px`, lineHeight: `${ROW}px`, whiteSpace: 'pre', padding: '0 10px', display: 'grid', gridTemplateColumns: '84px 402px auto', gap: '12px' } }, h('span.muted', {}, at.toString(16).toUpperCase().padStart(8, '0')), h('span', {}, hexes), h('span', {}, text)));
    }
    clear(inner, out);
    inspect();
  }
  function inspect() {
    const b = Array.from({ length: 4 }, (_, i) => cur + i < size ? byte(cur + i) : undefined), n = b.findIndex(x => x === undefined), have = n < 0 ? 4 : n, dv = new DataView(Uint8Array.from(b, x => x ?? 0).buffer);
    const v = (name, need, f) => have >= need && h('span', {}, h('span.muted', {}, `${name} `), h('span.mono', {}, String(f())));
    clear(place, `${cur} (0x${cur.toString(16).toUpperCase()})${lo() !== hi() ? `, ${hi() - lo() + 1} bytes selected` : ''} of ${size}`);
    clear(info, place, v('u8', 1, () => dv.getUint8(0)), v('u16', 2, () => dv.getUint16(0, true)), v('i16', 2, () => dv.getInt16(0, true)), v('i32', 4, () => dv.getInt32(0, true)), v('f32', 4, () => +dv.getFloat32(0, true).toPrecision(7)), h('span.spacer'), pages);
  }
  function go(i, e = i) {
    cur = Math.max(0, Math.min(size, i)); end = Math.max(0, Math.min(size, e)); half = null;
    const p = Math.min(Math.floor(cur / PAGE), Math.floor(Math.max(0, size - 1) / PAGE));
    if (p !== page) { page = p; layout(); }
    const y = Math.floor((cur - page * PAGE) / PER) * ROW;
    if (y < body.scrollTop || y + ROW > body.scrollTop + body.clientHeight) body.scrollTop = Math.max(0, y - body.clientHeight / 3);
    draw();
  }
  const change = async (offset, remove, hex, label) => { await post('edit', { path, seal: keep.checked && sum && offset + remove >= 0, ops: [{ op: 'bytes', offset, remove, hex }], label: `${label} in ${path.split('/').pop()}` }); };
  async function search() {
    const t = find.value, isHex = /^([0-9a-f]{2}\s*)+$/i.test(t.trim()) && /[\d\s]/.test(t.trim());
    const r = await get('find', { path, from: lo() + (hi() > lo() ? 1 : 0), ...(isHex ? { hex: t } : { text: t }) });
    if (r.offset < 0) throw new Error('Not found');
    go(r.offset, r.offset + r.length - 1);
  }
  async function bytes() {
    const out = [], a = lo(), z = Math.min(size - 1, hi());
    if (z - a > 4 << 20) throw new Error('Select less than 4 MB');
    for (let o = a; o <= z; o += 65536) out.push((await get('hex', { path, offset: o, length: Math.min(65536, z - o + 1) })).hex);
    return out.join('').toUpperCase().replace(/(..)(?=.)/g, '$1 ');
  }
  const copy = async () => { await navigator.clipboard.writeText(await bytes()); toast('Copied as hex'); };
  const remove = async () => { const a = lo(), n = Math.min(size, hi() + 1) - a; if (n > 0) { await change(a, n, '', 'Delete bytes'); go(a); } };
  async function paste(insert) {
    const t = (await navigator.clipboard.readText()).replace(/\s+/g, '');
    if (!t || t.length % 2 || /[^0-9a-f]/i.test(t)) throw new Error('The clipboard has no hex bytes');
    const a = lo(), n = t.length / 2;
    await change(a, insert ? 0 : Math.min(n, size - a), t, 'Paste bytes');
    go(a, a + n - 1);
  }
  function key(e) {
    if (e.target.matches('input, button')) return;
    const k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey, run = fn => { e.preventDefault(); e.stopPropagation(); attempt(fn); };
    const step = { arrowleft: -1, arrowright: 1, arrowup: -PER, arrowdown: PER, pageup: -PER * 20, pagedown: PER * 20 }[k];
    if (step) return run(() => { const n = Math.max(0, Math.min(size, cur + step)); go(n, e.shiftKey ? end : n); });
    if (k === 'home' || k === 'end') return run(() => go(ctrl ? k === 'home' ? 0 : size : k === 'home' ? cur - cur % PER : cur - cur % PER + PER - 1));
    if (ctrl) {
      if (k === 'c') run(copy); else if (k === 'x') run(async () => { await copy(); await remove(); }); else if (k === 'v') run(() => paste(e.shiftKey));
      else if (k === 'a') run(() => { cur = 0; end = Math.max(0, size - 1); draw(); }); else if (k === 'f') run(() => find.focus());
      return;
    }
    if (k === 'delete') return run(remove);
    if (k === 'escape') { half = null; return draw(); }
    if (/^[0-9a-f]$/.test(k)) run(async () => {
      if (half === null) { end = cur; half = parseInt(k, 16); return draw(); }
      const v = hex2(half * 16 + parseInt(k, 16)), at = cur;
      half = null;
      const c = chunks.get(Math.floor(at / CHUNK));
      if (c && at < size) c[at % CHUNK] = parseInt(v, 16); // shown at once, typing doesn't wait for the server
      if (at < size) go(at + 1);
      await change(at, at < size ? 1 : 0, v, 'Change byte');
      if (at >= size - 1) go(at + 1);
    });
  }
  const hit = e => e.target.closest('[data-i]')?.dataset.i;
  inner.addEventListener('pointerdown', e => { const i = hit(e); if (i === undefined || e.button) return; e.preventDefault(); root.focus({ preventScroll: true }); half = null; if (e.shiftKey) cur = +i; else cur = end = +i; drag = true; draw(); });
  inner.addEventListener('pointermove', e => { if (drag && e.buttons) { const i = hit(e); if (i !== undefined && +i !== cur) { cur = +i; draw(); } } else drag = false; });
  inner.addEventListener('contextmenu', e => { const i = hit(e); if (i === undefined) return; if (+i < lo() || +i > hi()) go(+i); menu(e, [
    { label: 'Copy', key: 'Ctrl+C', run: copy }, { label: 'Cut', key: 'Ctrl+X', run: async () => { await copy(); await remove(); } }, { label: 'Paste over', key: 'Ctrl+V', run: () => paste(false) }, { label: 'Paste and insert', key: 'Ctrl+Shift+V', run: () => paste(true) }, null,
    { label: 'Insert zeros…', run: async () => { const n = +await prompt('Insert zeros', '16', { hint: 'Amount of bytes' }); if (n > 0 && n <= 1 << 20) await change(lo(), 0, '00'.repeat(n), 'Insert bytes'); } },
    { label: 'Fill with zeros', run: () => { const a = lo(), n = Math.min(size, hi() + 1) - a; return change(a, n, '00'.repeat(n), 'Clear bytes'); } }, null, { label: 'Delete', key: 'Del', danger: true, run: remove }]); });
  const off = on('change', () => { if (root.isConnected) load().catch(() => {}); });
  const ro = new ResizeObserver(() => draw());
  ro.observe(body);
  root.dispose = () => { off(); ro.disconnect(); };
  root.goTo = go;
  attempt(load);
  return root;
}
