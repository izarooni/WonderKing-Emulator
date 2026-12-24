package com.izarooni.wkem.feature.portals;

import com.izarooni.wkem.client.meta.QuestMission;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.MapFactory;
import com.izarooni.wkem.io.meta.TemplateMap;
import com.izarooni.wkem.io.meta.TemplateMapPortal;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.Vector2D;

import java.awt.*;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

/**
 * Moves players between maps
 */
public class MapTransfers {

    private static final List<Consumer<Player>> listeners = new CopyOnWriteArrayList<>();
    private static volatile BiPredicate<Player, Short> questAccepted = (player, questID) -> {
        QuestMission quest = new QuestMission(questID);
        return player.getQuests().get(QuestMission.Status.InProgress).contains(quest)
                || player.getQuests().get(QuestMission.Status.Complete).contains(quest);
    };

    private MapTransfers() {
    }

    /**
     * Called after the player entered any map, including the first one. This is the place to send things that belong
     * to the map, such as items on the ground: packets sent earlier are discarded by the client.
     */
    public static void onEnter(Consumer<Player> listener) {
        listeners.add(listener);
    }

    /**
     * @param test if the player has received or completed a quest
     */
    public static void setQuestAccepted(BiPredicate<Player, Short> test) {
        questAccepted = test;
    }

    /**
     * Internal; use {@link Map#addEntity}
     */
    public static void entered(Player player) {
        PortalKeys.clear(player);
        listeners.forEach(l -> l.accept(player));
    }

    /**
     * Moves the player without any requirement
     *
     * @param location may be null for the usual place to appear
     * @return false if there is no such map
     */
    public static boolean transfer(Player player, int mapID, Vector2D location) {
        return transfer(player, mapID, location, PacketOperations.MapTransfer);
    }

    private static boolean transfer(Player player, int mapID, Vector2D location, PacketOperations op) {
        synchronized (player) {
            Map oldMap = player.getMap();
            if (oldMap == null) return false; // not in the game (anymore)

            Map newMap = player.getUser().getChannel().getMap(mapID);
            if (newMap == null) return false;

            player.setLocation(location == null ? getArrival(newMap.getTemplate(), oldMap.getId()) : new Vector2D(location));
            newMap.enter(player, op);
            return true;
        }
    }

    /**
     * Uses a portal in the player's current map
     *
     * @return false, changing nothing, if there is no such portal or the player may not use it
     */
    public static boolean usePortal(Player player, int destinationID) {
        // saving takes these two locks in the same order
        synchronized (PlayerGains.class) {
            return usePortalLocked(player, destinationID);
        }
    }

    private static boolean usePortalLocked(Player player, int destinationID) {
        synchronized (player) {
            Map map = player.getMap();
            if (map == null || player.getHp() < 1 || destinationID == 0) return false;

            // the reported position is not checked: the client only sends it when the movement changes
            Optional<TemplateMapPortal> portal = map.getTemplate().portals.stream()
                    .filter(p -> p.destinationID == destinationID && !p.hidden)
                    .filter(p -> isAllowed(player, p))
                    .min(Comparator.comparingInt(p -> p.getCenter().distance(player.getLocation())));
            if (portal.isEmpty() || player.getUser().getChannel().getMap(destinationID) == null) return false;

            short key = PortalKeys.getKey(destinationID);
            if (key != 0) {
                if (!PortalKeys.redeem(player, key, 1)) return false;
            } else {
                // only the portal to map 907 has one of these
                for (int i = 0; i < portal.get().items.length; i++) {
                    if (portal.get().itemCounts[i] < 1) continue;
                    if (!PortalKeys.redeem(player, (short) portal.get().items[i], portal.get().itemCounts[i])) return false;
                }
            }
            return transfer(player, destinationID, null);
        }
    }

    // [006409F0]
    private static boolean isAllowed(Player player, TemplateMapPortal portal) {
        // "Exceeded the maximum level"
        if ((portal.destinationID == 58 || portal.destinationID == 59) && (player.getLevel() & 0xFF) >= 200) return false;

        boolean restricted = false;
        for (int questID : portal.quests) {
            if (questID == 0) continue;
            if (questAccepted.test(player, (short) questID)) return true;
            restricted = true;
        }
        return !restricted; // "There are no missions."
    }

    /**
     * Returns a player to the town of the current map. A player with no hp left gets full hp.
     */
    public static boolean revive(Player player) {
        synchronized (player) {
            if (player.getMap() == null) return false;
            if (player.getHp() < 1) {
                player.setHp(player.getMaxHp()); // TODO placeholder; the original amount is not in the client
            }
            TemplateMap template = player.getMap().getTemplate();
            int townID = template.townID == 0 ? template.id : template.townID;
            return transfer(player, townID, getSpawn(townID), PacketOperations.PlayerRevive);
        }
    }

    /**
     * Brings a dead player back with full HP and MP
     *
     * @param town in the town of the map instead of where they died
     * @return false, changing nothing, if the player isn't dead
     */
    public static boolean resurrect(Player player, boolean town) {
        synchronized (player) {
            if (player.getMap() == null || player.getHp() > 0) return false;
            player.setMp(player.getMaxMp());
            if (town) return revive(player);
            player.setHp(player.getMaxHp());
            TemplateMap template = player.getMap().getTemplate();
            // the client reports y = 0 while in the air [00461FA0]
            Vector2D location = player.getLocation().getY() > 0 ? player.getLocation() : getSpawn(template);
            return transfer(player, template.id, location, PacketOperations.PlayerRevive);
        }
    }

    /**
     * The portal that leads back, or else the map's return point. Like the client, use the center of the area.
     */
    // [00444EC0]
    static Vector2D getArrival(TemplateMap map, int fromMapID) {
        return map.portals.stream()
                .filter(p -> p.leadsTo(fromMapID))
                .min(Comparator.comparing(p -> p.hidden))
                .map(TemplateMapPortal::getCenter)
                .orElseGet(() -> getSpawn(map));
    }

    static Vector2D getSpawn(TemplateMap map) {
        if (!map.returnPoints.isEmpty()) {
            Rectangle area = map.returnPoints.get(0);
            return new Vector2D(area.x + area.width / 2, area.y + area.height / 2);
        }
        if (!map.portals.isEmpty()) return map.portals.get(0).getCenter();
        return new Vector2D(map.mapWidth / 2, 1);
    }

    private static Vector2D getSpawn(int mapID) {
        TemplateMap map = MapFactory.get(mapID);
        return map == null ? null : getSpawn(map);
    }
}
