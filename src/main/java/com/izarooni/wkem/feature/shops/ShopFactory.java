package com.izarooni.wkem.feature.shops;

import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.io.meta.TemplateNpc;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.server.world.Map;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

/**
 * NPC stock. A shop has no id of its own, it belongs to the NPC with the same template id.
 */
public class ShopFactory {

    private static final int RecordSize = 4212;
    private static final int MaxItems = 150;

    private static final HashMap<Integer, List<ShopItem>> stocks = new HashMap<>();
    private static final HashMap<Integer, Integer> lowestPrices = new HashMap<>();

    private ShopFactory() {
    }

    // [00412020]
    static void load() throws IOException {
        stocks.clear();
        lowestPrices.clear();

        byte[] buffer;
        try (FileInputStream fin = DataReader.openFile(new File("value", "baseshopdata.dat"))) {
            buffer = fin.readAllBytes();
        }
        int checksum = 0;
        for (int i = 4; i < buffer.length; i++) checksum += buffer[i];

        EndianReader r = new EndianReader(buffer);
        if (r.readInt() != checksum) throw new IOException("baseshopdata checksum mismatch");
        byte version = r.readByte();
        if (version != 10) throw new IOException("unsupported baseshopdata version " + version);

        int count = r.readInt();
        for (int i = 0; i < count; i++) {
            int offset = 9 + i * RecordSize;
            r.seek(offset);
            int npcID = r.readInt(); // 0
            int itemCount = r.readInt(); // 4
            if (itemCount < 0 || itemCount > MaxItems) {
                throw new IOException(String.format("npc %d has %d items", npcID, itemCount));
            }
            ArrayList<ShopItem> items = new ArrayList<>(itemCount);
            for (int j = 0; j < itemCount; j++) {
                items.add(new ShopItem(
                        readInt(r, offset + 8 + j * 4), // 8 - item ids
                        readInt(r, offset + 608 + j * 4), // 608 - bundle sizes
                        readInt(r, offset + 1208 + j * 4), // 1208 - prices
                        readInt(r, offset + 1808 + j * 4))); // 1808 - level requirements
            }
            // 2408 - a second stock (count, int[150], int[150], int[150]) for the pet shop window [005866E0]
            // it is empty for every npc
            stocks.put(npcID, Collections.unmodifiableList(items));
        }
        for (int npcID : stocks.keySet()) {
            for (ShopItem item : getShop(npcID)) {
                lowestPrices.merge(item.id, item.price / item.bundle, Math::min);
            }
        }
    }

    private static int readInt(EndianReader r, int position) {
        r.seek(position);
        return r.readInt();
    }

    /**
     * Everything the data file lists for an NPC, including lists which aren't sold for zed through the shop window
     *
     * @return an empty list if the NPC has no stock
     */
    public static List<ShopItem> getStock(int npcID) {
        return stocks.getOrDefault(npcID, Collections.emptyList());
    }

    /**
     * @return the stock if the client opens the shop window for this NPC, otherwise an empty list
     */
    // [005C5330]
    public static List<ShopItem> getShop(int npcID) {
        TemplateNpc npc = NpcFactory.getNpc(npcID);
        if (npc == null || npc.unk1 != 2) return Collections.emptyList();
        // these open the cooking window instead, which requires a cookbook and ingredients [0052E3D0]
        if (npcID == 298 || npcID == 300 || npcID == 610) return Collections.emptyList();
        return getStock(npcID);
    }

    /**
     * @return the stock of a shop in the same map as the player, otherwise an empty list
     */
    static List<ShopItem> getNearbyShop(Player player, int npcID) {
        List<ShopItem> shop = getShop(npcID);
        if (shop.isEmpty() || !isNpcNearby(player, npcID)) return Collections.emptyList();
        return shop;
    }

    private static boolean isNpcNearby(Player player, int npcID) {
        Map map = player.getMap();
        if (map == null || map.getNpcs() == null) return false;
        for (Npc npc : map.getNpcs().values()) {
            if (npc.getTemplate().id == npcID) return true;
        }
        return false;
    }

    /**
     * The client displays the price from baseitemdata [0051A9B0]. Many high level equips have a price there which is
     * higher than what a shop asks for them, so the payment is limited to the cheapest shop price.
     */
    public static int getSellPrice(TemplateItem item) {
        return (int) Math.min(item.price, lowestPrices.getOrDefault((int) item.id, Integer.MAX_VALUE));
    }

    /**
     * "This item cannot be sold." [0051A9B0]
     */
    public static boolean isSellable(TemplateItem item) {
        return item.r11c[0] != 1; // 272
    }
}
