package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.feature.combat.MapDrops;
import com.izarooni.wkem.life.Player;

import java.util.List;

/**
 * The option "In Order": any member picks up the drops of the others, and they are given to the members in turn
 */
public class PartyLoot implements MapDrops.LootRule {

    @Override
    public boolean isShared(Player player, int ownerID) {
        return Parties.isSharedLoot(player, ownerID);
    }

    @Override
    public List<Player> getReceivers(Player player) {
        return Parties.getLooters(player);
    }

    @Override
    public void onReceived(Player receiver, MapDrops.Drop drop) {
        Parties.onLooted(receiver, drop.itemID, drop.quantity);
    }
}
