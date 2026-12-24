package com.izarooni.wkem.feature.mining;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;

/**
 * In the order in which the client uses them [005B2CA0]
 */
enum Pickaxe {
    // the rate and what is used up are from the item descriptions
    Gold(4351, 1, 120, false),
    Silver(4475, 3, 120, true),
    Normal(436, 2, 100, true);

    final short itemID;
    final int kind; // [005B3C00]
    final int rate; // percentage of the usual drop chances
    final boolean consumed;

    Pickaxe(int itemID, int kind, int rate, boolean consumed) {
        this.itemID = (short) itemID;
        this.kind = kind;
        this.rate = rate;
        this.consumed = consumed;
    }

    /**
     * @return null if the player has none
     */
    static Pickaxe of(Player player) {
        for (Pickaxe p : values()) {
            if (PlayerGains.countItem(player, p.itemID) > 0) return p;
        }
        return null;
    }
}
