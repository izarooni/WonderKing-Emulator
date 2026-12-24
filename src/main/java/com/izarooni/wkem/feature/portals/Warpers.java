package com.izarooni.wkem.feature.portals;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.shops.ShopFactory;
import com.izarooni.wkem.feature.shops.ShopItem;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.server.world.Map;

import java.util.List;

/**
 * Npcs that take players to other maps for money. Their destinations are in the same file as the stock of shops.
 */
class Warpers {

    private static final int TypeWarper = 13;

    private Warpers() {
    }

    /**
     * @return false, changing nothing, if the player can't be taken there
     */
    static boolean use(Player player, int npcID, int index, int mapID) {
        // the same order of locks as for portals
        synchronized (PlayerGains.class) {
            synchronized (player) {
                ShopItem destination = getDestination(player, npcID, index, mapID);
                if (destination == null || !PlayerGains.gainZed(player, -destination.price)) {
                    if (player.getUser() != null) player.getUser().sendPacket(WarperRequest.getResult(player, false));
                    return false;
                }
                // closes the window, so it has to come before the new map
                player.getUser().sendPacket(WarperRequest.getResult(player, true));
                return MapTransfers.transfer(player, mapID, null);
            }
        }
    }

    // [0063DC00]
    private static ShopItem getDestination(Player player, int npcID, int index, int mapID) {
        Map map = player.getMap();
        if (map == null || player.getHp() < 1 || NpcFactory.getNpc(npcID) == null || NpcFactory.getNpc(npcID).unk1 != TypeWarper) return null;
        if (map.getNpcs().values().stream().noneMatch(n -> n.getTemplate().id == npcID)) return null;
        List<ShopItem> destinations = ShopFactory.getStock(npcID);
        if (index >= destinations.size()) return null;
        ShopItem d = destinations.get(index);
        if (d.id != mapID || d.levelRequirement > (player.getLevel() & 0xFF)) return null;
        return player.getUser().getChannel().getMap(mapID) == null ? null : d;
    }
}
