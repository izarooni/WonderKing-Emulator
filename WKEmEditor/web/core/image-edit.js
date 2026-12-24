// Replacing pictures and parts of them. Pixels are { data: Uint8ClampedArray (RGBA), width, height }. Pixels of the game are
// read and written as raw bytes, because a canvas changes the colour of half transparent pixels.
import { get, post } from './api.js';
import { attempt, chooseFiles, dialog, h, toast } from './ui.js';

/** Pixels of a texture, or of a rectangle in it */
export async function readPixels(path, { x, y, w, h: height, format } = {}) {
  const b = await get('pixels', { path, x, y, w, h: height, format });
  const head = new DataView(b), width = head.getUint32(0, true), rows = head.getUint32(4, true);
  return { data: new Uint8ClampedArray(b, 8), width, height: rows };
}
/** Stages pixels at x, y of a texture. size ('512' or '512x256') is only for a picture which doesn't exist yet */
export const writePixels = (path, px, { x = 0, y = 0, format, size, label } = {}) =>
  post('pic', new Uint8Array(px.data.buffer, px.data.byteOffset, px.data.byteLength), { path, x, y, w: px.width, h: px.height, format, size, label });
export const blankPixels = (width, height) => ({ data: new Uint8ClampedArray(width * height * 4), width, height });

export function toCanvas(px) {
  const c = h('canvas', { width: px.width, height: px.height });
  c.getContext('2d').putImageData(new ImageData(px.data, px.width, px.height), 0, 0);
  return c;
}
/** Canvas from an image file or blob */
export async function decodeImage(blob) {
  let b;
  try { b = await createImageBitmap(blob); } catch { throw new Error(`${blob.name ?? 'This'} is not an image the browser can open`); }
  const c = h('canvas', { width: b.width, height: b.height });
  c.getContext('2d').drawImage(b, 0, 0);
  b.close();
  return c;
}
export const toBlob = canvas => new Promise((ok, no) => canvas.toBlob(b => b ? ok(b) : no(new Error('The picture could not be made')), 'image/png'));
export async function downloadPixels(px, name) {
  const url = URL.createObjectURL(await toBlob(toCanvas(px)));
  h('a', { href: url, download: name }).click();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}
/** Puts pixels on the system clipboard as a PNG */
export async function copyImage(px) {
  try { await navigator.clipboard.write([new ClipboardItem({ 'image/png': toBlob(toCanvas(px)) })]); }
  catch { throw new Error('The browser didn\'t allow access to the clipboard'); }
}
/** Canvas with the image on the system clipboard, or null */
export async function pasteImage() {
  let items;
  try { items = await navigator.clipboard.read(); } catch { throw new Error('The browser didn\'t allow access to the clipboard'); }
  for (const i of items) { const t = i.types.find(x => x.startsWith('image/')); if (t) return decodeImage(await i.getType(t)); }
  return null;
}

/** Pictures edited in other programs often have the game's magenta instead of transparency */
function dropMagenta(data) {
  let n = 0;
  for (let i = 0; i < data.length; i += 4) if (data[i] > 247 && data[i + 1] < 8 && data[i + 2] > 247 && data[i + 3] > 127) { data[i + 3] = 0; n++; }
  return n;
}

/** What the format leaves of the colours, for the preview */
export function asStored(data, format) {
  const step = (v, max) => Math.round(Math.round(v * max / 255) * 255 / max), hard = !['A4R4G4B4', 'DXT5', 'A8R8G8B8'].includes(format);
  if (format === 'A8R8G8B8') return data; // keeps everything
  const max = format === 'A4R4G4B4' ? 15 : 31;
  for (let i = 0; i < data.length; i += 4) {
    data[i + 3] = hard ? (data[i + 3] < 128 ? 0 : 255) : format === 'A4R4G4B4' ? step(data[i + 3], 15) : data[i + 3];
    for (let k = 0; k < 3; k++) data[i + k] = step(data[i + k], max);
  }
  return data;
}

/**
 * Shows how an image will look in the rectangle and stages it. Without a rectangle, the whole texture is replaced.
 * Resolves to true if something was staged.
 */
export async function placeImage({ path, x = 0, y = 0, w, h: height, format, image }) {
  const [old, info] = await Promise.all([readPixels(path, { x, y, w, h: height, format }), get('picinfo', { path, format })]);
  w = old.width; height = old.height;
  const same = image.width === w && image.height === height;
  let mode = same ? 'original' : image.width <= w && image.height <= height ? 'original' : 'fit';
  const scale = Math.max(1, Math.floor(Math.min(420 / w, 420 / height))), view = { maxWidth: '420px', maxHeight: '46vh', width: `${w * scale}px`, objectFit: 'contain' };
  const before = toCanvas(old), after = h('canvas', { width: w, height });
  for (const c of [before, after]) { c.className = 'checker pixel'; Object.assign(c.style, view, { border: '1px solid var(--line)' }); }
  const num = (label, v) => h('input', { type: 'number', value: v, 'aria-label': label, style: { width: '72px' }, oninput: draw });
  const left = num('Left', 0), top = num('Top', 0);
  const smooth = h('input', { type: 'checkbox', checked: image.width > w * 1.5, onchange: draw });
  const magenta = h('input', { type: 'checkbox', checked: true, onchange: draw });
  const keep = h('input', { type: 'checkbox', onchange: draw });
  const place = h('div.row', {}, h('span', {}, 'Left'), left, h('span', {}, 'Top'), top);
  const modes = h('select', { onchange: e => { mode = e.target.value; draw(); } }, [['original', 'Original size'], ['fit', 'Fit, keep proportions'], ['stretch', 'Stretch to the rectangle']].map(([v, t]) => h('option', { value: v, selected: v === mode }, t)));
  let result;
  function draw() {
    const c = after.getContext('2d', { willReadFrequently: true });
    let src = image;
    if (magenta.checked) {
      src = h('canvas', { width: image.width, height: image.height });
      const s = src.getContext('2d', { willReadFrequently: true });
      s.drawImage(image, 0, 0);
      const d = s.getImageData(0, 0, src.width, src.height);
      if (dropMagenta(d.data)) s.putImageData(d, 0, 0);
    }
    c.clearRect(0, 0, w, height);
    c.imageSmoothingEnabled = smooth.checked;
    c.imageSmoothingQuality = 'high';
    const k = mode === 'fit' ? Math.min(w / src.width, height / src.height) : 1;
    const dw = mode === 'stretch' ? w : Math.max(1, Math.round(src.width * k)), dh = mode === 'stretch' ? height : Math.max(1, Math.round(src.height * k));
    const cx = mode === 'fit' ? Math.round((w - dw) / 2) : 0, cy = mode === 'fit' ? Math.round((height - dh) / 2) : 0;
    c.drawImage(src, cx + (+left.value || 0), cy + (+top.value || 0), dw, dh);
    const d = c.getImageData(0, 0, w, height);
    if (keep.checked) for (let i = 0; i < d.data.length; i += 4) if (d.data[i + 3] < 8) d.data.set(old.data.subarray(i, i + 4), i);
    result = { data: d.data.slice(), width: w, height };
    c.putImageData(new ImageData(asStored(d.data, info.format), w, height), 0, 0);
  }
  draw();
  const side = (t, c) => h('div.col', {}, h('span.muted', {}, t), c);
  const check = (box, text) => h('label.row', { style: { gap: '6px' } }, box, text);
  const ok = await dialog({
    title: `Replace ${w} × ${height} pixels`, width: Math.min(900, Math.max(520, Math.min(420, w * scale) * 2 + 60)),
    body: h('div.col', {}, h('p.muted', {}, `The image has ${image.width} × ${image.height} pixels, it goes to ${x}, ${y} in ${path.split('/').pop()}.`),
      h('div.row', { style: { alignItems: 'flex-start' } }, side('Now', before), side('Result', after)),
      h('div.row', {}, h('span', {}, 'Size'), modes, place), check(smooth, 'Smooth when resizing'), check(magenta, 'Magenta becomes transparent'), check(keep, 'Keep the old picture where the image is transparent')),
    buttons: [{ label: 'Cancel', value: false }, { label: 'Replace', primary: true, run: async () => { const r = await writePixels(path, result, { x, y, format }); if (!r.changed) toast('The picture already looks like this'); return r.changed; } }],
  });
  return !!ok;
}

/** Lets the user choose an image file for the rectangle x, y, w, h (default: all) of a texture. True if something was staged. */
export async function replaceRegion({ path, x, y, w, h: height, format }) {
  const [file] = await chooseFiles({ accept: 'image/*' });
  if (!file) return false;
  return placeImage({ path, x, y, w, h: height, format, image: await decodeImage(file) });
}
/** Button for forms: replaceButton({ path, x, y, w, h }) */
export const replaceButton = (region, label = 'Replace picture…') => h('button', { type: 'button', onclick: () => attempt(() => replaceRegion(typeof region === 'function' ? region() : region)) }, label);
