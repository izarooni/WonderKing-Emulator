import { mountBalance, mountNpcs } from '../core/npc-list.js';
import { clear } from '../core/ui.js';

export default {
  id: 'monsters', title: 'Monsters', order: 21,
  async mount(el, params) {
    let table = params[0] === 'table', handle;
    const start = async p => { handle = await (table ? mountBalance(el) : mountNpcs(el, p, { base: 'monsters', monsters: true })); };
    const stop = () => { handle?.dispose?.(); for (const e of el.querySelectorAll('*')) e.dispose?.(); clear(el); };
    await start(params);
    return {
      async update(p) {
        if ((p[0] === 'table') !== table) { stop(); table = !table; await start(p); } else await handle?.update?.(p);
      },
      dispose: () => handle?.dispose?.(),
    };
  },
};
