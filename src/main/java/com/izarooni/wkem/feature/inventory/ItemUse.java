package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.GamePacketCreator;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Effects of using an item. What an item does is described by the record of basemagicdata.dat its template refers to
 */
public class ItemUse {

    public interface Handler {
        /**
         * Runs while PlayerGains.class is locked
         *
         * @return true if one of the item is used up, false if nothing happened
         */
        boolean use(Player player, Item item);
    }

    private static final int MagicRecordSize = 21060;
    // values at level 1; each is an array of 50 levels
    private static final int Duration = 1244, HpRecovery = 8044, MpRecovery = 8244;

    /** hp and mp by magic id, for magic that does nothing over time */
    private static final Map<Integer, int[]> recovery = new HashMap<>();
    private static final Map<Integer, Handler> byType = new ConcurrentHashMap<>();
    private static final Map<Integer, Handler> byItem = new ConcurrentHashMap<>();

    /**
     * For every item without a handler or instant recovery, e.g. buffs; see {@link TemplateItem#skillID}
     */
    public static volatile Handler fallback = (player, item) -> false;

    private ItemUse() {
    }

    public static void registerType(Item.Type type, Handler handler) {
        byType.put(type.Id, handler);
    }

    public static void registerItem(int itemID, Handler handler) {
        byItem.put(itemID, handler);
    }

    static void load() throws IOException {
        try (FileInputStream fis = DataReader.openFile(new File("value", "basemagicdata.dat"))) {
            EndianReader r = new EndianReader(fis.readAllBytes());
            int count = r.readInt(5);
            recovery.clear();
            for (int i = 0; i < count; i++) {
                int record = 9 + i * MagicRecordSize;
                int hp = r.readInt(record + HpRecovery), mp = r.readInt(record + MpRecovery);
                if (r.readInt(record + Duration) == 0 && (hp > 0 || mp > 0)) {
                    recovery.put(r.readInt(record), new int[]{Math.max(0, hp), Math.max(0, mp)});
                }
            }
        }
    }

    /**
     * @return hp and mp recovered at once by the item or null if that isn't what it does
     */
    public static int[] getRecovery(TemplateItem t) {
        // other types refer to magic with recovery as well but need something else, such as a pet
        if (t.itemTypeId != Item.Type.Consumable.Id && t.itemTypeId != Item.Type.Consumable_Heal.Id) return null;
        return recovery.get(t.skillID);
    }

    /**
     * Does not remove the item
     *
     * @return true if one of the item is used up
     */
    public static boolean apply(Player player, Item item) {
        if (player.getHp() <= 0) return false;
        Handler handler = byItem.get((int) item.getId());
        if (handler == null) handler = byType.get((int) item.getTemplate().itemTypeId);
        if (handler != null) return handler.use(player, item);

        int[] recover = getRecovery(item.getTemplate());
        if (recover == null) return fallback.use(player, item);
        synchronized (player) {
            if (player.getHp() <= 0) return false; // killed since the check above
            player.setHp((int) Math.min(player.getMaxHp(), (long) player.getHp() + recover[0]));
            player.setMp((int) Math.min(player.getMaxMp(), (long) player.getMp() + recover[1]));
        }
        PlayerItems.send(player, GamePacketCreator.getPlayerHpMp(player));
        return true;
    }
}
