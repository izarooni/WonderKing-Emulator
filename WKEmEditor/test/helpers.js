import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createApp } from '../server/main.js';
import { loadConfig } from '../server/config.js';
import { Workspace } from '../server/workspace.js';

const values = new Workspace({ valueDir: loadConfig().valueDir, clientDir: 'none', workDir: 'none' });
/** A file of the real value folder, decrypted. real('value/x.dat') */
export const real = p => values.read(p);

/** App on the real game files with its own work folder. Tests must not call save() or deploy() on it. */
export async function realApp() {
  const cfg = loadConfig();
  cfg.workDir = fs.mkdtempSync(path.join(os.tmpdir(), 'wkem-'));
  return createApp(cfg);
}
/** App with copies of a few files, for tests which save and deploy. files: { 'value/x.dat': Buffer } */
export async function tempApp(files, clientFiles = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'wkem-'));
  const cfg = { port: 0, valueDir: path.join(dir, 'value'), clientDir: path.join(dir, 'game'), workDir: path.join(dir, 'work') };
  const put = (f, b) => { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, b); };
  for (const [p, b] of Object.entries(files)) put(p.startsWith('value/') ? path.join(dir, p) : path.join(cfg.clientDir, p), b);
  for (const [p, b] of Object.entries(clientFiles)) put(path.join(cfg.clientDir, p), b);
  return Object.assign(await createApp(cfg), { dir });
}
