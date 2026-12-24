// Choosing an id by name, and the input for fields that refer to one.
import { allNames, linkTo, nameOf } from './api.js';
import { dialog, h } from './ui.js';

const TITLES = { map: 'map', npc: 'NPC or monster', item: 'item', skill: 'skill', quest: 'quest', pet: 'pet' };

/** Returns the id, or null */
export function pick(type, current) {
  return new Promise(resolve => {
    const all = allNames(type);
    const list = h('div', { role: 'listbox', style: { height: '50vh', overflow: 'auto' } });
    const input = h('input', { type: 'search', placeholder: 'Name or id', style: { width: '100%' }, oninput: () => draw() });
    let close, chosen = null, active = 0, shown = [];
    const draw = () => {
      const q = input.value.trim().toLowerCase();
      shown = all.filter(([id, n]) => !q || String(id).startsWith(q) || n.toLowerCase().includes(q)).slice(0, 300);
      active = q ? 0 : Math.max(0, shown.findIndex(([id]) => id === current));
      list.replaceChildren(...shown.map(([id, n], i) => h('button.quiet', { type: 'button', role: 'option', style: { display: 'flex', width: '100%' }, class: i === active ? 'on' : '', onclick: () => { chosen = id; close(); } },
        h('span.muted.num', { style: { width: '44px' } }, String(id)), n || h('span.muted', {}, 'no name'))));
      list.children[active]?.scrollIntoView({ block: 'center' });
    };
    input.addEventListener('keydown', e => {
      if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        e.preventDefault();
        list.children[active]?.classList.remove('on');
        active = Math.max(0, Math.min(shown.length - 1, active + (e.key === 'ArrowDown' ? 1 : -1)));
        list.children[active]?.classList.add('on');
        list.children[active]?.scrollIntoView({ block: 'nearest' });
      } else if (e.key === 'Enter') { e.preventDefault(); if (shown[active]) { chosen = shown[active][0]; close(); } }
    });
    const done = dialog({ title: `Choose ${TITLES[type] ?? type}`, body: h('div.col', {}, input, list), buttons: [{ label: 'None (0)', run: () => { chosen = 0; } }, { label: 'Cancel', run: () => { chosen = null; } }], width: 460 });
    close = () => list.closest('dialog').close();
    done.then(() => resolve(chosen));
    draw();
    input.focus();
  });
}

/** Number input with the name behind it. onchange(value) */
export function refInput(type, value, onchange, props = {}) {
  const name = h('span.name');
  const input = h('input', { type: 'number', value, ...props, onchange: () => { show(); onchange(+input.value); } });
  const show = () => {
    const v = +input.value, n = nameOf(type, v), link = v && n && linkTo(type, v);
    name.replaceChildren(v === 0 ? h('span.muted', {}, 'none') : link ? h('a', { href: link }, n) : n || h('span.warn', {}, 'unknown id'));
    name.title = n;
  };
  show();
  return h('span.ref', {}, input, h('button.quiet', { type: 'button', title: `Choose ${TITLES[type] ?? type}`, 'aria-label': `Choose ${TITLES[type] ?? type}`, onclick: async () => {
    const id = await pick(type, +input.value);
    if (id !== null && id !== +input.value) { input.value = id; show(); onchange(id); }
  } }, '…'), name);
}
