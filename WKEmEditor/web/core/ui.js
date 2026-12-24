// Small DOM helpers: elements, messages, dialogs and menus.

/** h('button.primary', { onclick }, 'Save', child) */
export function h(tag, props, ...children) {
  const [name, ...cls] = tag.split('.');
  const el = document.createElement(name || 'div');
  if (cls.length) el.className = cls.join(' ');
  if (props instanceof Node || typeof props !== 'object' || Array.isArray(props) || props === null) { children.unshift(props); props = null; }
  for (const [k, v] of Object.entries(props ?? {})) {
    if (v === undefined || v === null || v === false && !k.startsWith('aria-')) continue;
    if (k === 'class') el.classList.add(...v.split(' ').filter(Boolean));
    else if (k === 'style' && typeof v === 'object') for (const [a, b] of Object.entries(v)) a.startsWith('--') ? el.style.setProperty(a, b) : el.style[a] = b;
    else if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
    else if (k === 'dataset') Object.assign(el.dataset, v);
    else if (k in el && !['list', 'form', 'width', 'height'].includes(k)) el[k] = v;
    else el.setAttribute(k, v === true ? '' : v);
  }
  el.append(...children.flat(Infinity).filter(c => c !== null && c !== undefined && c !== false && c !== ''));
  return el;
}
export const clear = (el, ...children) => { el.replaceChildren(...children.flat(Infinity).filter(c => c || c === 0)); return el; };

export function toast(message, { error = false, action } = {}) {
  let box = document.getElementById('toasts');
  if (!box) document.body.append(box = h('div', { id: 'toasts', role: 'status' }));
  const t = h(`div.toast${error ? '.error' : ''}`, {}, h('span', {}, String(message)), action && h('button', { onclick: () => { t.remove(); action.run(); } }, action.label));
  if (document.querySelector('dialog[open]')) [...document.querySelectorAll('dialog[open]')].at(-1).append(box); else document.body.append(box);
  box.append(t);
  setTimeout(() => t.remove(), error ? 9000 : 4000);
}
/** Runs something and shows its error. Use it for every action: onclick: () => attempt(async () => {...}) */
export async function attempt(fn) {
  try { return await fn(); } catch (e) { console.error(e); toast(e.message, { error: true }); }
}

/** dialog({ title, body: Node, buttons: [{ label, primary, danger, value, run }] }) -> value, or null when closed. run() may throw to keep it open */
export function dialog({ title, body, buttons = [{ label: 'Close', value: null }], width }) {
  return new Promise(resolve => {
    const d = h('dialog', { style: width ? { width: `${width}px` } : {} });
    let result = null;
    const foot = h('div.row', { style: { justifyContent: 'flex-end', marginTop: '14px' } }, buttons.map(b => h(`button${b.primary ? '.primary' : ''}${b.danger ? '.danger' : ''}`, {
      type: 'button', onclick: () => attempt(async () => { result = b.run ? await b.run() : b.value ?? null; d.close(); }),
    }, b.label)));
    d.append(h('h3', { style: { marginBottom: '10px' } }, title), body ?? '', foot);
    d.addEventListener('close', () => {
      const t = d.querySelector('#toasts');
      if (t) document.body.append(t);
      d.remove(); resolve(result);
    });
    d.addEventListener('keydown', e => { if (e.key === 'Enter' && e.target.matches('input:not([type=checkbox])') && !e.defaultPrevented) { e.preventDefault(); foot.querySelector('.primary')?.click(); } });
    document.body.append(d);
    d.showModal();
  });
}
export const confirm = (title, text, label = 'Continue', danger = true) => dialog({ title, body: h('p', {}, text), buttons: [{ label: 'Cancel', value: false }, { label, danger, primary: !danger, value: true }] });
export async function prompt(title, value = '', { label = 'OK', hint, type = 'text' } = {}) {
  const input = h('input', { type, value, style: { width: '100%' } });
  setTimeout(() => { input.focus(); input.select(); });
  return dialog({ title, body: h('div.col', {}, hint && h('p.muted', {}, hint), input), buttons: [{ label: 'Cancel', value: null }, { label, primary: true, run: () => input.value }] });
}

/** menu(event, [{ label, key, run, disabled, danger } | null]) at the pointer. null is a line */
export function menu(e, items) {
  e.preventDefault();
  document.querySelector('.menu')?.remove();
  const m = h('div.menu', { role: 'menu' }, items.filter(x => x !== undefined && x !== false).map(i => i === null ? h('hr') : h(`button${i.danger ? '.danger' : ''}`, {
    role: 'menuitem', disabled: i.disabled, onclick: () => { close(); attempt(i.run); },
  }, i.label, i.key && h('kbd', {}, i.key))));
  const back = document.activeElement;
  const close = () => { m.remove(); removeEventListener('pointerdown', outside, true); removeEventListener('keydown', key, true); back?.focus?.({ preventScroll: true }); };
  const outside = ev => { if (!m.contains(ev.target)) close(); };
  const key = ev => {
    if (ev.key === 'Escape') { ev.stopPropagation(); close(); }
    const all = [...m.querySelectorAll('button:not(:disabled)')], n = all.indexOf(document.activeElement);
    if (ev.key === 'ArrowDown' || ev.key === 'ArrowUp') { ev.preventDefault(); ev.stopPropagation(); all[(n + (ev.key === 'ArrowDown' ? 1 : -1) + all.length) % all.length]?.focus(); }
  };
  (document.querySelector('dialog[open]') ?? document.body).append(m);
  m.style.left = `${Math.max(4, Math.min(e.clientX, innerWidth - m.offsetWidth - 4))}px`;
  m.style.top = `${Math.max(4, Math.min(e.clientY, innerHeight - m.offsetHeight - 4))}px`;
  addEventListener('pointerdown', outside, true);
  addEventListener('keydown', key, true);
  m.querySelector('button')?.focus();
}

/** Lets the user choose files. Returns a FileList array, empty when cancelled */
export function chooseFiles({ accept, multiple = false } = {}) {
  return new Promise(resolve => {
    const i = h('input', { type: 'file', accept, multiple });
    i.addEventListener('change', () => resolve([...i.files]));
    i.addEventListener('cancel', () => resolve([]));
    i.click();
  });
}
export const debounce = (fn, ms = 150) => { let t; return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); }; };
export const formatBytes = n => n < 1024 ? `${n} B` : n < 1048576 ? `${(n / 1024).toFixed(1)} KB` : `${(n / 1048576).toFixed(1)} MB`;
