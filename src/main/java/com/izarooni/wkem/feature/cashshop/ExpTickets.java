package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.StorageType;

/**
 * Cash items that give more experience for killing npcs while they are in the cash inventory: "Applied upon purchase"
 */
public class ExpTickets {

    private static final short Ticket120 = 3708, Ticket150 = 4256;

    private ExpTickets() {
    }

    /**
     * Both kinds add up, several of the same kind don't
     *
     * @return percentage of additional experience
     */
    public static int getBonus(Player player) {
        return (has(player, Ticket120) ? 20 : 0) + (has(player, Ticket150) ? 50 : 0);
    }

    private static boolean has(Player player, short itemID) {
        int now = CashItem.now();
        return player.getStorage().get(StorageType.Cash)
                .findItem(i -> i.getId() == itemID && !(i instanceof CashItem && ((CashItem) i).isExpired(now)))
                .findAny().isPresent();
    }
}
