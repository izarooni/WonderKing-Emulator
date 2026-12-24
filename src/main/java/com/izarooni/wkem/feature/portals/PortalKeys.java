package com.izarooni.wkem.feature.portals;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Items that are used up to enter a map. The client first sends the item in an Inventory_Update (63) request and
 * then the Map_Transfer request [006413C0].
 */
public class PortalKeys {

    // player ID -> item used and not redeemed yet
    private static final ConcurrentHashMap<Integer, Short> used = new ConcurrentHashMap<>();

    private PortalKeys() {
    }

    /**
     * @return item needed to enter the map, 0 if none
     */
    // [006413C0] these are constants in the client
    static short getKey(int mapID) {
        switch (mapID) {
            case 60: return 3346;
            case 148: return 3345; // "One Stone of Potential."
            case 580: return 4527; // "Way Starter Item"
            default: return 0;
        }
    }

    public static short[] getKeys() {
        return new short[]{getKey(60), getKey(148), getKey(580)};
    }

    public static boolean isKey(short itemID) {
        return itemID == getKey(60) || itemID == getKey(148) || itemID == getKey(580);
    }

    /**
     * To be called when a key was taken from the player by the item use request
     */
    public static void onItemUsed(Player player, short itemID) {
        if (isKey(itemID)) used.put(player.getId(), itemID);
    }

    /**
     * Accepts a key that was just used, or takes it now if the item use request didn't
     */
    static boolean redeem(Player player, short itemID, int quantity) {
        if (quantity == 1 && used.remove(player.getId(), itemID)) return true;
        return PlayerGains.countItem(player, itemID) >= quantity && PlayerGains.takeItem(player, itemID, quantity);
    }

    static void clear(Player player) {
        used.remove(player.getId());
    }
}
