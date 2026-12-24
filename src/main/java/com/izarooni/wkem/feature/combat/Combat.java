package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.server.world.Map;

/**
 * State changes of npcs in combat. Everything here can be called from any thread.
 */
public class Combat {

    private Combat() {
    }

    /**
     * Take HP from an npc and tell everyone in the map
     *
     * @return false if the npc is already dead or can't be damaged
     */
    // TODO experience and drops for the player
    public static boolean damageNpc(Player player, Map map, Npc npc, int damage) {
        NpcCombatData data = NpcCombatData.get(npc.getTemplate().id);
        if (damage < 1 || data == null || !data.isAttackable() || npc.getMaxHp() < 1) return false;

        // sending inside the lock keeps the packets in the same order as the changes
        synchronized (npc) {
            if (npc.isDead()) return false;
            npc.setHp(Math.max(0, npc.getHp() - damage));
            boolean killed = npc.getHp() == 0;
            if (killed) npc.die();
            map.sendPacket(CombatPackets.getNpcHpMp(npc));
            // the client never kills an npc by itself
            if (killed) map.sendPacket(GamePacketCreator.getNpcDisappear(npc.getObjectID()));
        }
        return true;
    }

    /**
     * Respawn dead npcs. Called every second for maps with players
     */
    public static void update(Map map) {
        if (map.getNpcs() == null) return;
        long now = System.currentTimeMillis();
        for (Npc npc : map.getNpcs().values()) {
            synchronized (npc) {
                if (npc.isDead() && now >= npc.getRespawnTime()) {
                    npc.respawn();
                    map.sendPacket(GamePacketCreator.getNpcAppear(npc));
                }
            }
        }
    }
}
