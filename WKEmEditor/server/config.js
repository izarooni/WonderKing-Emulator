import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const appDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const defaults = { port: 4780, valueDir: '../value', clientDir: 'D:/WonderKingUS', workDir: 'work' };

export function loadConfig(file = path.join(appDir, 'config.json')) {
  const cfg = { ...defaults, ...(fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : {}) };
  for (const k of ['valueDir', 'clientDir', 'workDir']) cfg[k] = path.resolve(appDir, cfg[k]);
  return cfg;
}
