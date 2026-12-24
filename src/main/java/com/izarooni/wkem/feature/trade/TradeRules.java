package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.feature.quests.QuestFactory;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * Which items may change hands. The trade window itself only refuses quest deliveries and gacha items [00521CB0], the
 * rest comes from the checks of the sales agency [005EFCE0].
 */
class TradeRules {

    private static final int RecordSize = 932;
    /** "Gacha items cannot be traded." above this rarity */
    private static final int MaxRarity = 10;
    /** the only item the client refuses by its id */
    private static final short OldSnackStall = 1458;

    private static final Set<Short> bound = new HashSet<>();

    private TradeRules() {
    }

    static void load() throws IOException {
        try (FileInputStream fin = DataReader.openFile(new File("value", "baseitemdata.dat"))) {
            EndianReader r = new EndianReader(fin.readAllBytes());
            r.seek(5);
            int count = r.readInt();
            bound.clear();
            for (int i = 0; i < count; i++) {
                int offset = 9 + i * RecordSize;
                // "This item cannot be traded!"; the flag at 272 is "This item cannot be sold!", e.g. arrows
                if (r.readUnsignedInt(offset + 68) != 0) bound.add((short) r.readUnsignedInt(offset));
            }
        }
    }

    /**
     * @return the client's message for an item that can't be traded or null if it can
     */
    static String getRefusal(Item item) {
        if (item.getStats().getRarity() < 0 || item.getStats().getRarity() > MaxRarity) return "Gacha items cannot be traded.";
        if (isDelivery(item)) return "Delivery items cannot be traded.";
        if (bound.contains(item.getId()) || item.getId() == OldSnackStall || Item.getHomeStorage(item.getTemplate()) == StorageType.Cash) {
            return "This item cannot be traded!";
        }
        return null;
    }

    private static boolean isDelivery(Item item) {
        return QuestFactory.getQuests().stream().anyMatch(q -> q.deliverItem == (item.getId() & 0xFFFF));
    }
}
