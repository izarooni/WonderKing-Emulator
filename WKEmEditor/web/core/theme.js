// Light, night, or the setting of the computer. The colours are light-dark() pairs in style.css, so only color-scheme changes.
import { emit } from './api.js';

const KEY = 'wkem-theme', system = matchMedia('(prefers-color-scheme: dark)');
export const THEMES = [['auto', 'Same as computer'], ['light', 'Light'], ['night', 'Night']];
export const theme = () => document.documentElement.dataset.theme || 'auto';
export const isNight = () => theme() === 'night' || theme() === 'auto' && system.matches;

/** Canvases which use colours of the theme redraw on('theme', ...) */
export function setTheme(value) {
  document.documentElement.dataset.theme = value;
  try { localStorage.setItem(KEY, value); } catch { /* lasts until the page is closed */ }
  emit('theme', isNight());
}
system.addEventListener('change', () => { if (theme() === 'auto') emit('theme', isNight()); });
addEventListener('storage', e => { if (e.key === KEY) { document.documentElement.dataset.theme = e.newValue || 'auto'; emit('theme', isNight()); } });
