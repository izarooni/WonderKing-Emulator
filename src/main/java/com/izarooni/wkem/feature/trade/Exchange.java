package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;

/**
 * The inventories of both players before and after a trade. Everything is calculated with copies, so the players only
 * change if all of it is possible, and can be changed back. PlayerGains.class must be locked from the creation of the
 * exchange until it's done.
 */
class Exchange {

    private static class Side {
        final Player player;
        final Storage equipBefore, itemBefore, equipAfter, itemAfter;
        final int zedBefore;
        int zedAfter;

        Side(Player player) {
            this.player = player;
            equipBefore = copy(player.getStorage().get(StorageType.Equip));
            itemBefore = copy(player.getStorage().get(StorageType.Item));
            equipAfter = copy(equipBefore);
            itemAfter = copy(itemBefore);
            zedBefore = zedAfter = player.getZed();
        }

        void set(Storage equip, Storage item, int zed) {
            replace(player.getStorage().get(StorageType.Equip), equip);
            replace(player.getStorage().get(StorageType.Item), item);
            player.setZed(zed);
        }
    }

    private final Side a, b;

    Exchange(Trade trade) {
        a = new Side(trade.getOffers()[0].player);
        b = new Side(trade.getOffers()[1].player);
    }

    /**
     * To be called for both offers before any {@link #give}, so that players with full inventories can still swap
     *
     * @return false if something isn't there anymore
     */
    boolean take(TradeOffer offer) {
        Side from = offer.player == a.player ? a : b;
        if (offer.zed > from.zedAfter || !offer.removeFrom(from.equipAfter, from.itemAfter)) return false;
        from.zedAfter -= offer.zed;
        return true;
    }

    /**
     * @return false if the other player can't hold it
     */
    boolean give(TradeOffer offer) {
        Side to = offer.player == a.player ? b : a;
        if ((long) to.zedAfter + offer.zed > Integer.MAX_VALUE || !offer.addTo(to.equipAfter, to.itemAfter)) return false;
        to.zedAfter += offer.zed;
        return true;
    }

    void apply() {
        a.set(a.equipAfter, a.itemAfter, a.zedAfter);
        b.set(b.equipAfter, b.itemAfter, b.zedAfter);
    }

    void undo() {
        a.set(a.equipBefore, a.itemBefore, a.zedBefore);
        b.set(b.equipBefore, b.itemBefore, b.zedBefore);
    }

    private static Storage copy(Storage storage) {
        Storage copy = new Storage(storage.getType(), storage.getCapacity(), storage.getBags());
        storage.forEach(i -> copy.putItem(i.getInventorySlot(), i.copy(i.getQuantity())));
        return copy;
    }

    /**
     * Slots with the same content keep their item
     */
    private static void replace(Storage storage, Storage content) {
        for (int slot = 0; slot < storage.getCapacity(); slot++) {
            Item old = storage.getItem(slot), item = content.getItem(slot);
            if (old == null && item == null) continue;
            if (old != null && item != null && old.getId() == item.getId() && old.getQuantity() == item.getQuantity()
                    && TradeOffer.sameStats(old, item)) {
                continue;
            }
            if (old != null) storage.removeItem(old);
            if (item != null) storage.putItem((byte) slot, item.copy(item.getQuantity()));
        }
    }
}
