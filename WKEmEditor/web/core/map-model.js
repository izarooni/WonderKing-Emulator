// A map as the view sees it: kinds of objects, their rectangles and the ground below something.
import { nameOf } from './api.js';

/**
 * Everything that can be selected. file: which file of the map ('data' or 'spawns'), layer: the switch that shows it.
 * The keys are the table ids of the formats mapData and mapSpawns.
 */
export const KINDS = {
  spawns: { one: 'NPC or monster', many: 'NPCs and monsters', file: 'spawns', layer: 'npcs', format: 'mapSpawns' },
  portals: { one: 'Portal', many: 'Portals', file: 'spawns', layer: 'portals', format: 'mapSpawns' },
  returnPoints: { one: 'Return point', many: 'Return points', file: 'spawns', layer: 'points', format: 'mapSpawns' },
  effects: { one: 'Effect', many: 'Effects', file: 'spawns', layer: 'effects', format: 'mapSpawns' },
  footholds: { one: 'Ground', many: 'Ground', file: 'data', layer: 'ground', format: 'mapData' },
  animationsFront: { one: 'Animated object', many: 'Animated objects', file: 'data', layer: 'objects', format: 'mapData', picture: 'animation' },
  tilesFront: { one: 'Object', many: 'Objects', file: 'data', layer: 'objects', format: 'mapData', picture: 'tile' },
  animations: { one: 'Animation', many: 'Animations', file: 'data', layer: 'animations', format: 'mapData', picture: 'animation' },
  tiles: { one: 'Tile', many: 'Tiles', file: 'data', layer: 'tiles', format: 'mapData', picture: 'tile' },
  backgrounds: { one: 'Background layer', many: 'Background layers', file: 'data', layer: 'background', format: 'mapData' },
};
export const LAYERS = [['npcs', 'NPCs and monsters'], ['portals', 'Portals'], ['points', 'Return points'], ['effects', 'Effects'], ['ground', 'Ground'],
  ['objects', 'Objects (in front or behind)'], ['animations', 'Animations'], ['tiles', 'Tiles'], ['background', 'Background']];
export const MAP_LAYER = 10; // animations on this layer belong to the map, lower numbers to that background layer

export const keyOf = (kind, index) => `${kind}/${index}`;
export const parseKey = key => { const [kind, index] = key.split('/'); return { kind, index: +index }; };

export class MapModel {
  constructor(data) {
    Object.assign(this, data);
    for (const k of Object.keys(KINDS)) this.lists[k] ??= [];
    this.arrangeSpawns();
  }
  has(key) { const { kind, index } = parseKey(key); return !!this.lists[kind]?.[index]; }
  get(key) { const { kind, index } = parseKey(key); return this.lists[kind][index]; }
  path(kind) { return this.paths[KINDS[kind].file]; }

  /** Rectangle in the coordinates of the object's layer */
  rect(key) {
    const { kind } = parseKey(key), o = this.get(key);
    if (kind !== 'backgrounds') return o;
    if (!o.parts.length) return { x: 0, y: 0, w: o.w, h: o.h };
    const x = Math.min(...o.parts.map(p => p.x)), y = Math.min(...o.parts.map(p => p.y));
    return { x, y, w: Math.max(...o.parts.map(p => p.x + p.w)) - x, h: Math.max(...o.parts.map(p => p.y + p.h)) - y };
  }
  /** Background layer an object scrolls with, or -1 */
  layerOf(key) {
    const { kind, index } = parseKey(key);
    if (kind === 'backgrounds') return index;
    const l = kind === 'animations' ? this.get(key).layer : MAP_LAYER;
    return l >= 0 && l < this.lists.backgrounds.length && l < MAP_LAYER ? l : -1;
  }
  label(key) {
    const { kind, index } = parseKey(key), o = this.get(key);
    if (kind === 'spawns') return nameOf('npc', o.npc) || `NPC ${o.npc}`;
    if (kind === 'portals') { const d = o.destinations.filter(Boolean); return d.length ? d.map(id => nameOf('map', id) || `Map ${id}`).join(', ') : 'No destination'; }
    if (kind === 'footholds') return { 1: 'Slope up', 2: 'Slope down', 3: 'Floor', 6: 'Ceiling' }[o.type] ?? 'Moving platform';
    if (kind === 'effects') return `Effect ${o.kind}`;
    if (kind === 'tiles' || kind === 'tilesFront') return `Picture ${o.picture}`;
    if (kind === 'animations' || kind === 'animationsFront') return `Picture ${o.frames[0]?.picture ?? '?'}, ${o.frames.length} ${o.frames.length === 1 ? 'frame' : 'frames'}`;
    if (kind === 'backgrounds') return `Layer ${index}`;
    return `${KINDS[kind].one} ${index + 1}`;
  }

  /** Height of the ground at x, for things standing between top and bottom. null if there is none */
  groundAt(x, top, bottom) {
    let best = null;
    for (const f of this.lists.footholds) {
      if (f.type === 6 || x < f.x || x > f.x + f.w) continue;
      const y = f.type === 1 ? f.y + f.h * (1 - (x - f.x) / (f.w || 1)) : f.type === 2 ? f.y + f.h * (x - f.x) / (f.w || 1) : f.y;
      if (y >= top && y <= bottom + 20 && (best === null || Math.abs(y - bottom) < Math.abs(best - bottom))) best = y;
    }
    return best;
  }
  /** Gives every spawn a place inside its area: .at = [x, y] of its feet. Spawns with the same area stand side by side */
  arrangeSpawns() {
    const same = new Map();
    for (const s of this.lists.spawns) { const k = [s.x, s.y, s.w, s.h].join(); if (!same.has(k)) same.set(k, []); same.get(k).push(s); }
    for (const group of same.values()) group.forEach((s, i) => {
      const x = s.x + s.w * (i + 1) / (group.length + 1);
      s.at = [x, this.groundAt(x, s.y, s.y + s.h) ?? s.y + s.h];
    });
  }
}
