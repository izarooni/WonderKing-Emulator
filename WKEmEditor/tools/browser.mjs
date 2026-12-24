// Drives a headless Chrome for checking the web page, without dependencies.
//   node tools/browser.mjs <url> [--out shot.png] [--size 1440x900] [--dark] [--wait ms] [--step "js expression"]...
// Steps run in order in the page, may be async, and print their result. "shot:file.png" as a step takes a screenshot there.
// Prints console errors. Exit code 1 if there were any.
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const args = process.argv.slice(2), url = args.shift(), steps = [];
const opt = { size: '1440x900', wait: '1200' };
while (args.length) { const a = args.shift().slice(2); if (a === 'dark') opt.dark = true; else if (a === 'step') steps.push(args.shift()); else opt[a] = args.shift(); }
const [width, height] = opt.size.split('x').map(Number);
const exe = ['C:/Program Files/Google/Chrome/Application/chrome.exe', 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'].find(f => fs.existsSync(f));
const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'wkem-chrome-'));
const chrome = spawn(exe, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${profile}`, '--no-first-run', `--window-size=${width},${height}`, 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
const ws = await new Promise((resolve, reject) => {
  let log = '';
  chrome.stderr.on('data', d => { log += d; const m = /ws:\/\/\S+/.exec(log); if (m) resolve(m[0]); });
  setTimeout(() => reject(new Error('Chrome did not start: ' + log)), 20000).unref();
});
const port = new URL(ws).port, target = (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find(t => t.type === 'page');
const sock = new WebSocket(target.webSocketDebuggerUrl);
await new Promise(r => sock.onopen = r);
let id = 0, errors = 0;
const waiting = new Map();
sock.onmessage = m => {
  const d = JSON.parse(m.data);
  if (d.id) return waiting.get(d.id)?.(d);
  const p = d.params;
  if (d.method === 'Runtime.exceptionThrown') { errors++; console.log('EXCEPTION', p.exceptionDetails.exception?.description ?? p.exceptionDetails.text); }
  if (d.method === 'Runtime.consoleAPICalled' && p.type === 'error') { errors++; console.log('CONSOLE', p.args.map(a => a.description ?? a.value).join(' ')); }
  if (d.method === 'Log.entryAdded' && p.entry.level === 'error') { errors++; console.log('LOG', p.entry.text, p.entry.url ?? ''); }
};
const send = (method, params = {}) => new Promise(r => { waiting.set(++id, r); sock.send(JSON.stringify({ id, method, params })); });
const sleep = ms => new Promise(r => setTimeout(r, ms));
const shot = async f => { const r = await send('Page.captureScreenshot', { format: 'png' }); fs.writeFileSync(f, Buffer.from(r.result.data, 'base64')); console.log('saved', f); };
try {
  for (const m of ['Runtime.enable', 'Log.enable', 'Page.enable']) await send(m);
  await send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false });
  await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: opt.dark ? 'dark' : 'light' }] });
  await send('Page.navigate', { url });
  await sleep(+opt.wait);
  for (const s of steps) {
    if (s.startsWith('shot:')) { await shot(s.slice(5)); continue; }
    const r = await send('Runtime.evaluate', { expression: `(async () => (${s}))()`, awaitPromise: true, returnByValue: true, userGesture: true });
    console.log('>', s.slice(0, 80), '=>', r.result.exceptionDetails ? (errors++, r.result.exceptionDetails.exception?.description) : JSON.stringify(r.result.result.value));
    await sleep(400);
  }
  if (opt.out) await shot(opt.out);
} finally { sock.close(); chrome.kill(); await sleep(300); try { fs.rmSync(profile, { recursive: true, force: true }); } catch {} }
process.exit(errors ? 1 : 0);
