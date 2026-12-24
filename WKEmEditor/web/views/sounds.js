// Music, voices and sound effects: listen, replace, add, copy and remove.
import { get, isDirty, linkTo, nameOf, on, post } from '../core/api.js';
import { attempt, chooseFiles, clear, confirm, debounce, dialog, formatBytes, h, menu, prompt, toast } from '../core/ui.js';

const KINDS = [
  ['music', 'Music', /^sound\/bgm\d+\.mp3$/i, 'bgm'],
  ['voices', 'Voices', /^sound\/talksound\d+\.mp3$/i, 'talksound'],
  ['effects', 'Sound effects'],
];
const CSS = `
.so-list{overflow:auto;flex:1;min-height:0;outline:none}
.so-list table{border-collapse:collapse;width:100%}
.so-list td,.so-list th{padding:3px 10px;text-align:left;border-bottom:1px solid color-mix(in srgb,var(--line) 50%,transparent)}
.so-list th{position:sticky;top:0;background:var(--panel);font-weight:500;font-size:12px;color:var(--muted);z-index:1}
.so-list tr{content-visibility:auto}
.so-list tbody tr.sel{background:var(--accent-bg)}
.so-list td.num,.so-list th.num{text-align:right}
.so-page audio{height:32px;width:270px}
.so-page .row[hidden]{display:none}
.so-page{display:flex;flex-direction:column;height:100%}`;

/** Any audio file the browser can read, as 16 bit WAV */
async function toWav(file, { rate, channels }) {
  const context = new OfflineAudioContext(channels, 1, rate); // decoding converts to the rate of the context
  let audio;
  try { audio = await context.decodeAudioData(await file.arrayBuffer()); } catch { throw new Error(`${file.name ?? 'This'} is not a sound the browser can open`); }
  const source = Array.from({ length: audio.numberOfChannels }, (_, i) => audio.getChannelData(i)), n = audio.length;
  const out = new DataView(new ArrayBuffer(44 + n * channels * 2)), text = (o, s) => [...s].forEach((c, i) => out.setUint8(o + i, c.charCodeAt(0)));
  text(0, 'RIFF'); out.setUint32(4, out.byteLength - 8, true); text(8, 'WAVEfmt '); out.setUint32(16, 16, true); out.setUint16(20, 1, true); out.setUint16(22, channels, true);
  out.setUint32(24, rate, true); out.setUint32(28, rate * channels * 2, true); out.setUint16(32, channels * 2, true); out.setUint16(34, 16, true); text(36, 'data'); out.setUint32(40, n * channels * 2, true);
  for (let i = 0, o = 44; i < n; i++) for (let c = 0; c < channels; c++, o += 2) {
    const v = channels === 1 ? source.reduce((s, x) => s + x[i], 0) / source.length : source[c % source.length][i];
    out.setInt16(o, Math.max(-1, Math.min(1, v)) * 32767, true);
  }
  return out.buffer;
}
function save(blob, name) {
  const url = URL.createObjectURL(blob);
  h('a', { href: url, download: name }).click();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}
const time = s => s < 10 ? `${s.toFixed(2)} s` : `${Math.floor(s / 60)}:${String(Math.round(s % 60)).padStart(2, '0')}`;

let copied = null; // { id, wav } of the last copied effect

async function mount(el, params) {
  if (!document.getElementById('so-css')) document.head.append(h('style', { id: 'so-css' }, CSS));
  let kind = 'music', files = [], effects = { sounds: [], used: 0, capacity: 0 }, sel = null, shown = [];
  const player = h('audio', { controls: true, 'aria-label': 'Player' }), playing = h('span.muted'), tabs = h('div.tabs'), tools = h('div.row'), room = h('span.muted');
  const search = h('input', { type: 'search', 'aria-label': 'Filter', placeholder: 'Number or NPC', oninput: debounce(() => draw()) });
  const empty = h('input', { type: 'checkbox', onchange: () => draw() }), emptyLabel = h('label.row', { style: { gap: '5px' } }, empty, 'Show empty numbers');
  const list = h('div.so-list', { tabIndex: 0, onkeydown: key });
  let url = null;
  el.append(h('div.so-page', {}, tabs, h('div.bar', {}, search, emptyLabel, room, h('span.spacer'), playing, player), h('div.bar', {}, tools), list));

  const isEffect = () => kind === 'effects', id = x => isEffect() ? x.id : x.path;
  const title = x => isEffect() ? `Effect ${x.id}` : x.path.replace(/^sound\//, '');
  const bytes = async x => isEffect() ? get('effect', { id: x.id }) : get('raw', { path: x.path });
  async function play(x) {
    if (isEffect() && !x.size) return;
    const b = await bytes(x);
    if (url) URL.revokeObjectURL(url);
    player.src = url = URL.createObjectURL(new Blob([b], { type: isEffect() ? 'audio/wav' : 'audio/mpeg' }));
    playing.textContent = title(x);
    await player.play().catch(e => { if (e.name !== 'AbortError' && e.name !== 'NotAllowedError') throw new Error(`${title(x)} can't be played: ${e.message}`); });
  }
  async function replace(x) {
    if (!isEffect()) {
      const [f] = await chooseFiles({ accept: '.mp3,audio/mpeg' });
      if (!f) return;
      const b = new Uint8Array(await f.arrayBuffer());
      if (!(b[0] === 0x49 && b[1] === 0x44 && b[2] === 0x33) && !(b[0] === 0xFF && (b[1] & 0xE0) === 0xE0)) throw new Error(`${f.name} is not an MP3 file, the game needs one`);
      await post('raw', b, { path: x.path });
    } else {
      const [f] = await chooseFiles({ accept: 'audio/*' });
      if (!f) return;
      const rate = h('select', {}, [11025, 22050, 44100].map(r => h('option', { value: r, selected: r === (x.rate || 22050) }, `${r} Hz`)));
      const channels = h('select', {}, [[1, 'Mono'], [2, 'Stereo']].map(([v, t]) => h('option', { value: v, selected: v === (x.channels || 1) }, t)));
      const ok = await dialog({ title: `${x.size ? 'Replace' : 'Add'} effect ${x.id}`, body: h('div.col', {}, h('p', {}, `${f.name} is converted to the format of the game.`), h('div.row', {}, rate, channels), x.size > 0 && h('p.muted', {}, `The sound now takes ${time(x.seconds)}. A shorter one is filled up with silence.`)),
        buttons: [{ label: 'Cancel', value: false }, { label: x.size ? 'Replace' : 'Add', primary: true, run: async () => { await post('effect', await toWav(f, { rate: +rate.value, channels: +channels.value }), { id: x.id }); return true; } }] });
      if (!ok) return;
    }
    toast(`${title(x)} was replaced`);
  }
  async function add() {
    if (isEffect()) { const free = effects.sounds.find(s => !s.size && s.id > 0); if (!free) throw new Error('All 1500 numbers are in use'); return replace(free); }
    const prefix = KINDS.find(k => k[0] === kind)[3], used = new Set(files.map(f => +/(\d+)\.mp3$/i.exec(f.path)[1]));
    let n = 1;
    while (used.has(n)) n++;
    const number = await prompt(`Add ${kind === 'music' ? 'music' : 'a voice'}`, String(n), { type: 'number', label: 'Choose file…', hint: 'The number the game knows it by' });
    if (number === null) return;
    if (!/^\d+$/.test(number) || used.has(+number)) throw new Error(`${number} is not a free number`);
    await replace({ path: `sound/${prefix}${number.padStart(3, '0')}.mp3` });
  }
  async function remove(x) {
    if (isEffect()) { await post('effect', new Uint8Array(0), { id: x.id }); toast(`Effect ${x.id} is silent now. Undo brings it back.`); return; }
    if (!await confirm('Delete sound?', `${title(x)} is removed when you save, and from the game when you deploy.`, 'Delete')) return;
    await post('file', { op: 'delete', paths: [x.path] });
  }
  const copy = async x => { if (isEffect() && x.size) { copied = { id: x.id, wav: await bytes(x) }; toast(`Copied effect ${x.id}`); drawTools(); } };
  const paste = async x => {
    if (!isEffect() || !copied) return;
    if (copied.id === x.id) return;
    await post('effect', copied.wav, { id: x.id });
    toast(`Effect ${x.id} is now the same as ${copied.id}`);
  };
  const duplicate = async x => {
    const used = new Set(files.map(f => f.path.toLowerCase())), m = /^(.*?)(\d+)\.mp3$/i.exec(x.path);
    let n = +m[2] + 1;
    while (used.has(`${m[1]}${String(n).padStart(3, '0')}.mp3`.toLowerCase())) n++;
    await post('file', { op: 'copy', paths: [x.path], to: `${m[1]}${String(n).padStart(3, '0')}.mp3` });
    toast(`Copied to ${m[1].replace(/^sound\//, '')}${String(n).padStart(3, '0')}.mp3`);
  };
  const actions = x => isEffect() ? [
    { label: 'Play', key: 'Enter', disabled: !x.size, run: () => play(x) }, { label: 'Replace…', run: () => replace(x) }, { label: 'Download', disabled: !x.size, run: async () => save(new Blob([await bytes(x)]), `sound${String(x.id).padStart(3, '0')}.wav`) }, null,
    { label: 'Copy', key: 'Ctrl+C', disabled: !x.size, run: () => copy(x) }, { label: 'Paste over', key: 'Ctrl+V', disabled: !copied, run: () => paste(x) }, { label: 'Make silent', key: 'Del', danger: true, disabled: !x.size, run: () => remove(x) },
  ] : [
    { label: 'Play', key: 'Enter', run: () => play(x) }, { label: 'Replace…', run: () => replace(x) }, { label: 'Download', run: async () => save(new Blob([await bytes(x)]), title(x)) }, null,
    { label: 'Duplicate', key: 'Ctrl+D', run: () => duplicate(x) }, { label: 'Delete', key: 'Del', danger: true, run: () => remove(x) }];
  const current = () => shown.find(x => id(x) === sel);
  function drawTools() {
    const x = current();
    clear(tools, h('button', { onclick: () => attempt(add) }, 'Add…'), x ? actions(x).filter(Boolean).map(a => h(`button${a.danger ? '.danger' : ''}`, { disabled: a.disabled, onclick: () => attempt(a.run) }, a.label)) : h('span.muted', {}, 'Select a sound to replace, copy or remove it.'));
  }
  function choose(x) {
    sel = id(x);
    for (const r of list.querySelectorAll('tbody tr')) r.classList.toggle('sel', r.dataset.id === String(sel));
    list.querySelector('tr.sel')?.scrollIntoView({ block: 'nearest' });
    drawTools();
  }
  function draw() {
    clear(tabs, KINDS.map(([k, t]) => h('button', { class: k === kind ? 'on' : '', 'aria-pressed': String(k === kind), onclick: () => { location.hash = `#/sounds/${k}`; } }, t)));
    emptyLabel.hidden = !isEffect();
    search.placeholder = isEffect() ? 'Number or NPC' : 'File name';
    room.textContent = isEffect() ? `${formatBytes(effects.capacity - effects.used)} free of ${formatBytes(effects.capacity)}` : '';
    const q = search.value.trim().toLowerCase(), npcNames = s => s.npcs.map(n => nameOf('npc', n) || `NPC ${n}`);
    const all = isEffect() ? effects.sounds.filter(s => s.size || empty.checked || String(s.id) === q) : files;
    shown = all.filter(x => !q || (isEffect() ? String(x.id) === q || npcNames(x).some(n => n.toLowerCase().includes(q)) : title(x).toLowerCase().includes(q)));
    const row = (x, cells) => h('tr', { dataset: { id: id(x) }, class: id(x) === sel ? 'sel' : '', onclick: () => { choose(x); list.focus({ preventScroll: true }); }, ondblclick: () => attempt(() => play(x)), oncontextmenu: e => { choose(x); menu(e, actions(x)); } },
      h('td', { style: { width: '40px' } }, h('button.quiet', { title: 'Play', 'aria-label': `Play ${title(x)}`, disabled: isEffect() && !x.size, onclick: e => { e.stopPropagation(); choose(x); attempt(() => play(x)); } }, '▶')), cells);
    const top = list.scrollTop;
    clear(list, shown.length ? h('table', {}, h('thead', {}, h('tr', {}, h('th'), isEffect() ? [h('th', {}, 'Number'), h('th.num', {}, 'Length'), h('th', {}, 'Format'), h('th', {}, 'Used by')] : [h('th', {}, 'File'), h('th.num', {}, 'Size')])),
      h('tbody', {}, shown.map(x => row(x, isEffect() ? [h('td', {}, String(x.id)), h('td.num', {}, x.size ? time(x.seconds) : h('span.muted', {}, 'empty')), h('td.muted', {}, x.size ? `${x.rate} Hz, ${x.bits} bit, ${x.channels === 2 ? 'stereo' : 'mono'}` : ''),
        h('td', {}, x.npcs.slice(0, 6).flatMap((n, i) => { const t = nameOf('npc', n) || `NPC ${n}`, l = linkTo('npc', n); return [i ? ', ' : '', l ? h('a', { href: l, onclick: e => e.stopPropagation() }, t) : t]; }), x.npcs.length > 6 && ` and ${x.npcs.length - 6} more`)]
        : [h('td', {}, `${isDirty(x.path) ? '• ' : ''}${title(x)}`), h('td.num', {}, formatBytes(x.size))])))) : h('p.empty', {}, q ? 'Nothing found.' : 'No sounds.'));
    list.scrollTop = top;
    drawTools();
  }
  function key(e) {
    if (e.target.closest('button, a') && e.key === 'Enter') return;
    const x = current(), k = e.key.toLowerCase(), ctrl = e.ctrlKey || e.metaKey, run = fn => { e.preventDefault(); e.stopPropagation(); attempt(fn); };
    if (k === 'arrowdown' || k === 'arrowup') run(() => { const n = shown[Math.max(0, Math.min(shown.length - 1, shown.indexOf(x) + (k === 'arrowdown' ? 1 : -1)))]; if (n) choose(n); });
    else if (!x) return;
    else if (k === 'enter') run(() => play(x));
    else if (k === 'delete') run(() => remove(x));
    else if (ctrl && k === 'c') run(() => copy(x));
    else if (ctrl && k === 'v') run(() => paste(x));
    else if (ctrl && k === 'd' && !isEffect()) run(() => duplicate(x));
  }
  async function load() {
    if (isEffect()) effects = await get('effects');
    else { const re = KINDS.find(k => k[0] === kind)[2]; files = (await get('files')).filter(f => re.test(f.path)); }
    draw();
  }
  async function show(p) {
    kind = KINDS.some(k => k[0] === p[0]) ? p[0] : 'music';
    sel = p[1] === undefined ? null : isEffect() ? +p[1] : p[1];
    await load();
    const x = current();
    if (x) choose(x);
  }
  const off = on('change', () => attempt(load));
  await show(params);
  return { update: show, dispose() { off(); player.pause(); player.removeAttribute('src'); if (url) URL.revokeObjectURL(url); } };
}

export default { id: 'sounds', title: 'Sounds', order: 220, mount };
