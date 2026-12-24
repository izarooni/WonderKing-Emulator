import { routes } from '../core/api.js';
import { mountNpcs } from '../core/npc-list.js';

routes.npc = id => `#/npcs/${id}`; // forwards to monsters if it is one

export default { id: 'npcs', title: 'NPCs', order: 20, mount: (el, params) => mountNpcs(el, params, { base: 'npcs', monsters: false }) };
