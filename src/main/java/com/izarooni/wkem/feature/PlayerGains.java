package com.izarooni.wkem.feature;

import com.izarooni.wkem.feature.inventory.InventoryPackets;
import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.feature.jobs.Progress;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;

import java.util.function.ToIntFunction;

/**
 * The only way features give or take items, money and experience. Implementations also notify the client.
 * Signatures are fixed. Items and money are owned by the inventory feature, experience by the jobs feature.
 */
public class PlayerGains {

    private static volatile ToIntFunction<Player> huntingBonus = player -> 0;

    private PlayerGains() {
    }

    /**
     * @param bonus percentage of additional experience for killing npcs
     */
    static void setHuntingBonus(ToIntFunction<Player> bonus) {
        huntingBonus = bonus;
    }

    /**
     * @return false, changing nothing, if there is not enough space
     */
    public static synchronized boolean giveItem(Player player, short itemID, int quantity) {
        if (quantity < 1 || ItemFactory.getBaseItem(itemID) == null) return false;
        return PlayerItems.give(player, new Item(itemID, quantity));
    }

    public static int countItem(Player player, short itemID) {
        return PlayerItems.count(player, itemID);
    }

    /**
     * @return false, changing nothing, if the player has fewer than the quantity
     */
    public static synchronized boolean takeItem(Player player, short itemID, int quantity) {
        return PlayerItems.take(player, itemID, quantity);
    }

    /**
     * @param delta may be negative
     * @return false, changing nothing, if the player can't afford it
     */
    public static synchronized boolean gainZed(Player player, int delta) {
        long zed = (long) player.getZed() + delta;
        if (zed < 0 || zed > Integer.MAX_VALUE) return false;
        player.setZed((int) zed);
        if (player.getUser() != null) player.getUser().sendPacket(InventoryPackets.getMoney(player));
        return true;
    }

    // not synchronized here, callers may already hold the lock of the player
    public static void gainExp(Player player, long exp) {
        Progress.gainExp(player, exp);
    }

    /**
     * Experience for killing an npc, more with an exp ticket
     */
    public static void gainHuntingExp(Player player, long exp) {
        int bonus = huntingBonus.applyAsInt(player);
        Progress.gainExp(player, exp + exp * bonus / 100, bonus);
    }
}
