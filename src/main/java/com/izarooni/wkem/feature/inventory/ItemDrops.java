package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;

/**
 * Connects dropping from the inventory to whatever keeps items on the ground
 */
public class ItemDrops {

    public interface Handler {
        /**
         * The item has already left the inventory. Runs while PlayerGains.class is locked
         *
         * @param item quantity and stats of what was dropped; money is item 435 with the amount as its quantity
         * @return false if it can't be put on the ground, in which case the player gets it back
         */
        boolean drop(Player player, Item item);
    }

    /**
     * Without a handler every drop is refused so that nothing is lost
     */
    public static volatile Handler handler;

    private ItemDrops() {
    }
}
