package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;


/**
 * Read-only view of the player's rows in cash_items, for the packets that show equipment.
 * Replaced as a whole after each {@link CashTransaction}, so it must never be modified. StorageTable leaves it out.
 */
public class CashStorage extends Storage {

    public CashStorage(StorageType type, Iterable<CashItem> items) {
        super(type, CashTransaction.CAPACITY, CashTransaction.BAGS);
        for (CashItem item : items) {
            putItem(item.getInventorySlot(), new CashItem(item, item.getQuantity()));
        }
    }
}
