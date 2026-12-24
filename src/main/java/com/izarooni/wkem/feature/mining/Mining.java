package com.izarooni.wkem.feature.mining;

import com.izarooni.wkem.event.PlayerChatRequest;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.combat.NpcCombatData;
import com.izarooni.wkem.feature.combat.NpcCombatData.Loot;
import com.izarooni.wkem.feature.inventory.InventoryPackets;
import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.server.world.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The client only says when a player starts and stops. It shows a bar that fills up again and again, and the server
 * hands out ore each time it's full.
 */
public class Mining {

    static final long UpdateInterval = 250;
    /** 1800 frames [005B3CE0] */
    static final long RoundMillis = 30_000;
    /** the client counts the pickaxes when a round begins, so the used one must be gone by then */
    static final long HeadStart = 500;

    /**
     * The npc in the wall of both mines. The client doesn't say what can be found, but its drops are nearly all ores, so
     * they are most likely what the original server used.
     */
    private static final int OreNpc = 196;
    /** sender of chat lines from the server */
    private static final short SystemMessage = 7001;

    private static final Logger LOGGER = LoggerFactory.getLogger(Mining.class);
    private static final ConcurrentHashMap<Player, Session> sessions = new ConcurrentHashMap<>();

    private static class Session {
        final Map map;
        final long nextResult;

        Session(Map map, long nextResult) {
            this.map = map;
            this.nextResult = nextResult;
        }
    }

    private Mining() {
    }

    // [005B2D70]
    static boolean isMine(Map map) {
        return map != null && (map.getId() == 890 || map.getId() == 891);
    }

    static boolean isMining(Player player) {
        return sessions.containsKey(player);
    }

    static void start(Player player, long now) {
        Map map = player.getMap();
        if (!isMine(map) || player.getHp() < 1) return;
        Pickaxe pickaxe = Pickaxe.of(player);
        if (pickaxe == null) return;
        sessions.put(player, new Session(map, now + RoundMillis - HeadStart));
        map.sendPacket(MiningPackets.getStart(player.getId(), pickaxe));
    }

    /**
     * Also tells the player's own client, which doesn't end the animation by itself
     */
    static void stop(Player player) {
        sessions.remove(player);
        Map map = player.getMap();
        if (map != null) map.sendPacket(MiningPackets.getStop(player.getId()));
    }

    static void update(long now) {
        sessions.forEach((player, session) -> {
            try {
                if (!player.isInGame() || player.getMap() != session.map || player.getHp() < 1) {
                    sessions.remove(player, session);
                } else if (now >= session.nextResult) {
                    // fails if the player has stopped or started again in the meantime
                    if (sessions.replace(player, session, new Session(session.map, session.nextResult + RoundMillis))) finishRound(player);
                }
            } catch (RuntimeException e) { // would stop the periodic task
                sessions.remove(player);
                LOGGER.error("Mining failed for {}", player.getUsername(), e);
            }
        });
    }

    private static void finishRound(Player player) {
        synchronized (PlayerGains.class) {
            Pickaxe pickaxe = Pickaxe.of(player);
            if (pickaxe == null) {
                stop(player);
                return;
            }
            List<Loot> loot = NpcCombatData.get(OreNpc).roll(ThreadLocalRandom.current(), pickaxe.rate);
            Collections.shuffle(loot);
            if (loot.size() > MiningPackets.MaxItems) loot = loot.subList(0, MiningPackets.MaxItems);
            if (!loot.isEmpty() && loot.stream().noneMatch(l -> PlayerItems.canHold(player, l.itemID, l.quantity))) {
                endFull(player); // the pickaxe isn't used up
                return;
            }
            if (pickaxe.consumed && !PlayerGains.takeItem(player, pickaxe.itemID, 1)) {
                stop(player);
                return;
            }
            List<Short> found = new ArrayList<>();
            for (Loot l : loot) {
                if (PlayerGains.giveItem(player, l.itemID, l.quantity)) found.add(l.itemID);
            }
            if (!found.isEmpty()) player.getUser().sendPacket(MiningPackets.getResult(found));
            if (found.size() < loot.size()) endFull(player);
        }
    }

    private static void endFull(Player player) {
        player.getUser().sendPacket(PlayerChatRequest.getChatText(SystemMessage, "Your inventory is full, you stopped mining"));
        // the client has no packet for this, but it stops mining when something is dropped. This drops no money
        player.getUser().sendPacket(InventoryPackets.getDropMoney(player.getZed()));
        stop(player);
    }
}
