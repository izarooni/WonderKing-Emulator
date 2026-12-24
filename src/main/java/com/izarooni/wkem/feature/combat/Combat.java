package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.io.meta.TemplateNpc;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.server.world.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.ObjLongConsumer;
import java.util.function.Consumer;

/**
 * State changes of npcs and players in combat. Everything here can be called from any thread.
 */
public class Combat {

    public interface KillListener {
        void onKill(Player player, Npc npc);
    }

    /**
     * how long only the killer may pick up a drop. The client is told the time but not where it comes from, so this
     * value is made up
     */
    public static final int DropOwnerSeconds = 10;

    private static final Logger LOGGER = LoggerFactory.getLogger(Combat.class);
    private static final List<KillListener> killListeners = new CopyOnWriteArrayList<>();
    private static volatile ObjLongConsumer<Player> expReward = PlayerGains::gainHuntingExp;
    private static final List<Consumer<Player>> deathListeners = new CopyOnWriteArrayList<>();

    private Combat() {
    }

    /**
     * Called once per death, after experience and drops are given, on the thread of the killer
     */
    public static void addKillListener(KillListener listener) {
        killListeners.add(listener);
    }

    /**
     * @param reward gives the experience of a killed npc, called without any locks
     */
    public static void setExpReward(ObjLongConsumer<Player> reward) {
        expReward = reward;
    }

    /**
     * Take HP from an npc and tell everyone in the map
     *
     * @return false if the npc is already dead or can't be damaged
     */
    public static boolean damageNpc(Player player, Map map, Npc npc, int damage) {
        return damageNpc(player, map, npc, damage, 0);
    }

    /**
     * @param direction where the hit pushes the npc, see {@link NpcMotion#getDirection}
     */
    static boolean damageNpc(Player player, Map map, Npc npc, int damage, int direction) {
        NpcCombatData data = NpcCombatData.get(npc.getTemplate().id);
        if (damage < 1 || data == null || !data.isAttackable() || npc.getMaxHp() < 1) return false;

        boolean killed;
        // sending inside the lock keeps the packets in the same order as the changes; nobody can enter the map meanwhile
        synchronized (map) {
            if (npc.isDead()) return false;
            npc.setHp(Math.max(0, npc.getHp() - damage));
            npc.getMotion().push(data, direction, System.currentTimeMillis());
            killed = npc.getHp() == 0;
            if (killed) npc.die();
            map.sendPacket(CombatPackets.getNpcHpMp(npc));
            // the client never kills an npc by itself
            if (killed) map.sendPacket(GamePacketCreator.getNpcDisappear(npc.getObjectID()));
        }
        if (killed) reward(player, map, npc, data);
        return true;
    }

    private static void reward(Player player, Map map, Npc npc, NpcCombatData data) {
        TemplateNpc template = NpcFactory.getNpc(npc.getTemplate().id);
        if (template.exp > 0) expReward.accept(player, template.exp);

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<NpcCombatData.Loot> loot = data.roll(rng);
        int left = npc.getMinX(), right = Math.max(left, npc.getMaxX());
        int x = npc.getLocation().getX() - (loot.size() - 1) * 15;
        for (NpcCombatData.Loot l : loot) {
            map.getDrops().spawn(player.getId(), DropOwnerSeconds, l.itemID, l.quantity,
                    Math.max(left, Math.min(right, x)), npc.getLocation().getY());
            x += 30;
        }
        for (KillListener listener : killListeners) {
            try {
                listener.onKill(player, npc);
            } catch (RuntimeException e) {
                LOGGER.error("kill listener failed for {}", npc, e);
            }
        }
    }

    /**
     * Called every second for maps with players
     */
    public static void update(Map map) {
        long now = System.currentTimeMillis();
        synchronized (map) {
            for (Npc npc : map.getNpcs().values()) {
                if (npc.isDead() && now >= npc.getRespawnTime()) {
                    npc.respawn();
                    map.sendPacket(GamePacketCreator.getNpcAppear(npc));
                }
            }
        }
        map.getDrops().expire();
    }

    /**
     * Called after a player died, without a lock on them
     */
    public static void addDeathListener(Consumer<Player> listener) {
        deathListeners.add(listener);
    }

    /**
     * Take HP from a player. The client has already lowered its own HP when the damage was reported by it.
     */
    public static void damagePlayer(Player player, int damage) {
        Map map = player.getMap();
        synchronized (player) {
            if (damage < 1 || map == null || player.getHp() < 1) return;
            player.setHp(Math.max(0, player.getHp() - damage));
            if (player.getHp() > 0) return;
            map.sendPacket(CombatPackets.getPlayerDeath(player));
        }
        deathListeners.forEach(l -> l.accept(player));
    }
}
