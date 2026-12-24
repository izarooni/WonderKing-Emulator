// A form for one record, made from the field descriptions of its format. Every change is staged at once.
import { get, on, setValues } from './api.js';
import { attempt, h, menu, toast } from './ui.js';
import { refInput } from './picker.js';

const LIMITS = { u8: [0, 255], i8: [-128, 127], u16: [0, 65535], i16: [-32768, 32767], u32: [0, 4294967295], i32: [-2147483648, 2147483647], f32: [] };
export const optionsOf = e => Array.isArray(e) ? e.map((v, i) => [i, v]) : Object.entries(e).map(([k, v]) => [+k, v]);

/** Input for a scalar field or list column. onchange(value) may return a promise */
export function valueInput(f, value, onchange) {
  if (f.computed || f.readonly) return h('output', {}, String(value));
  if (f.bit !== undefined || f.flag) return h('input', { type: 'checkbox', checked: !!value, onchange: e => onchange(e.target.checked ? 1 : 0) });
  if (f.enum) {
    const opts = optionsOf(f.enum);
    return h('select', { onchange: e => onchange(+e.target.value) }, opts.map(([v, t]) => h('option', { value: v, selected: v === value }, `${t} (${v})`)),
      !opts.some(([v]) => v === value) && h('option', { value, selected: true }, `unknown (${value})`));
  }
  if (f.type === 'str') return f.len > 60
    ? h('textarea', { value, rows: Math.min(8, Math.ceil(f.len / 70)), maxLength: f.len - 1, onchange: e => onchange(e.target.value.replace(/\r?\n/g, f.newline ?? '\n')) })
    : h('input', { type: 'text', value, maxLength: f.len - 1, onchange: e => onchange(e.target.value) });
  if (f.type === 'hex') return h('textarea.mono', { value: value.replace(/(..)(?=.)/g, '$1 '), rows: Math.min(6, Math.ceil(f.len / 24)), spellcheck: false, onchange: e => onchange(e.target.value) });
  const [min, max] = LIMITS[f.type] ?? [];
  if (f.ref) return refInput(f.ref, value, onchange, { min, max });
  return h('input', { type: 'number', value, min, max, step: f.type === 'f32' ? 'any' : 1, onchange: e => onchange(e.target.value === '' ? 0 : +e.target.value) });
}

/** Editable rows for a field of type list. onchange(rows) */
export function listInput(f, rows, onchange) {
  const set = next => onchange(next);
  const blank = () => Object.fromEntries(f.columns.map(c => [c.name, c.default ?? (c.type === 'str' ? '' : 0)]));
  return h('div.col', {}, rows.length ? h('div.scroll', {}, h('table.rows', {}, h('thead', {}, h('tr', {}, h('th', {}, '#'), f.columns.map(c => h('th', { title: c.help }, c.label || c.name)), h('th'))),
    h('tbody', {}, rows.map((row, i) => h('tr', { oncontextmenu: e => { if (!e.target.matches('input, textarea')) menu(e, [
      { label: 'Duplicate', disabled: rows.length >= f.max, run: () => set(rows.toSpliced(i + 1, 0, { ...row })) },
      { label: 'Move up', disabled: i === 0, run: () => { const n = rows.slice(); [n[i - 1], n[i]] = [n[i], n[i - 1]]; set(n); } },
      { label: 'Move down', disabled: i === rows.length - 1, run: () => { const n = rows.slice(); [n[i + 1], n[i]] = [n[i], n[i + 1]]; set(n); } },
      { label: 'Delete', danger: true, run: () => set(rows.toSpliced(i, 1)) }]); } },
      h('td.muted.num', {}, String(i + 1)), f.columns.map(c => h('td', {}, valueInput(c, row[c.name], v => set(rows.with(i, { ...row, [c.name]: v }))))),
      h('td', {}, h('button.quiet.danger', { type: 'button', title: 'Delete row', 'aria-label': `Delete row ${i + 1}`, onclick: () => set(rows.toSpliced(i, 1)) }, '×'))))))) : h('p.muted', {}, 'Empty'),
  h('div.row', {}, h('button', { type: 'button', disabled: rows.length >= f.max, onclick: () => set([...rows, blank()]) }, 'Add row'), h('span.muted', {}, `${rows.length} of ${f.max}`)));
}

/**
 * recordForm({ path, table, index, only?, skip?, title? }) -> element. Follows changes made elsewhere (undo, other views).
 * only/skip: names of fields or groups. Call el.dispose() when removing it (the shell does it for #view).
 */
export function recordForm({ path, table, index, only, skip = [], showUnknown = false }) {
  const root = h('div.form');
  const wanted = f => (showUnknown || !f.hidden) && !skip.includes(f.name) && !skip.includes(f.group) && (!only || only.includes(f.name) || only.includes(f.group));
  const save = (name, value, label) => attempt(async () => {
    try { await setValues(path, table, index, { [name]: value }, label); }
    catch (e) { await draw(); throw e; }
  });
  let drawing = 0;
  async function draw() {
    const turn = ++drawing, r = await get('row', { path, table, index });
    if (turn !== drawing) return;
    const focus = root.contains(document.activeElement) ? document.activeElement.closest('[data-field]')?.dataset.field : null;
    const focusAt = focus && [...root.querySelectorAll(`[data-field="${CSS.escape(focus)}"] :is(input,select,textarea,button)`)].indexOf(document.activeElement);
    const groups = new Map();
    for (const f of r.fields.filter(wanted)) { const g = f.group ?? ''; if (!groups.has(g)) groups.set(g, []); groups.get(g).push(f); }
    root.replaceChildren(...[...groups].map(([g, fields]) => {
      const body = h('div.fields', {}, fields.map(f => fieldElement(f, r)));
      return g ? h('fieldset', {}, h('legend', {}, g), body) : body;
    }));
    if (focus) root.querySelectorAll(`[data-field="${CSS.escape(focus)}"] :is(input,select,textarea,button)`)[focusAt]?.focus({ preventScroll: true });
  }
  function fieldElement(f, r) {
    const value = r.values[f.name], text = f.label || f.name, label = `${r.label || r.key}: ${text}`;
    const head = h('span', { title: f.help }, text);
    if (f.type === 'list') return h('div.field.wide', { dataset: { field: f.name } }, head, listInput(f, value, v => save(f.name, v, label)));
    if (f.array) return h('div.field.wide', { dataset: { field: f.name } }, head, h('div.array', {}, value.map((v, i) => h('label', {}, f.names?.[i] ?? String(i + (f.first ?? 0)), valueInput(f, v, x => save(`${f.name}.${i}`, x, label))))));
    const wide = f.wide || f.type === 'hex' || f.type === 'str' && f.len > 60;
    return h(`${f.ref ? 'div' : 'label'}.field${wide ? '.wide' : ''}`, { dataset: { field: f.name } }, head, valueInput(f, value, v => save(f.name, v, label)));
  }
  const off = on('change', () => { if (root.isConnected) draw().catch(() => root.replaceChildren(h('p.muted', {}, 'This record no longer exists.'))); });
  root.dispose = off;
  root.ready = draw().catch(e => { root.replaceChildren(h('p.danger', {}, e.message)); toast(e.message, { error: true }); });
  return root;
}
