package com.izarooni.wkem.feature.shops;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Shops run by NPCs. The client has its own copy of every stock and opens the window without asking the server, so
 * there is nothing to send until something is bought or sold.
 */
public class ShopsFeature implements Feature {

    @Override
    public void init() throws Exception {
        ShopFactory.load();

        PacketOperations.NPC_Buy_Item.handler = ShopBuyRequest.class;
        PacketOperations.NPC_Sell_Item.handler = ShopSellRequest.class;

        Commands.register("shops", "shops", (player, args) -> getShops(player));
        Commands.register("shopstock", "shopstock <npc id> [first index]", ShopsFeature::getStock);
        Commands.register("shopbuy", "shopbuy <npc id> <index> [quantity]", ShopsFeature::buy);
        Commands.register("shopsell", "shopsell <npc id> <bag: 0 equip, 1 item> <slot> [quantity]", ShopsFeature::sell);
    }

    private static String getShops(Player player) {
        if (player.getMap() == null || player.getMap().getNpcs() == null) return "No shops in this map";
        String shops = player.getMap().getNpcs().values().stream()
                .filter(n -> !ShopFactory.getShop(n.getTemplate().id).isEmpty())
                .map(ShopsFeature::describe)
                .collect(Collectors.joining(", "));
        return shops.isEmpty() ? "No shops in this map" : shops;
    }

    private static String describe(Npc npc) {
        int id = npc.getTemplate().id;
        String name = NpcFactory.getNpc(id).name;
        int end = name.indexOf('\0');
        return String.format("%s (%d) at %d, %d", end < 0 ? name : name.substring(0, end), id,
                npc.getLocation().getX(), npc.getLocation().getY());
    }

    private static String getStock(Player player, String[] args) {
        if (args.length < 1) return "shopstock <npc id> [first index]";
        List<ShopItem> shop = ShopFactory.getShop(Integer.parseInt(args[0]));
        if (shop.isEmpty()) return "Not a shop";
        StringBuilder sb = new StringBuilder();
        int first = args.length > 1 ? Math.max(0, Integer.parseInt(args[1])) : 0;
        for (int i = first; i < shop.size() && i < first + 10; i++) {
            ShopItem item = shop.get(i);
            sb.append(String.format("[%d] %s x%d: %d  ", i,
                    ItemFactory.getBaseItem((short) item.id).name, item.bundle, item.price));
        }
        return sb.append(shop.size()).append(" in total").toString();
    }

    private static String buy(Player player, String[] args) {
        if (args.length < 2) return "shopbuy <npc id> <index> [quantity]";
        int npcID = Integer.parseInt(args[0]), index = Integer.parseInt(args[1]);
        List<ShopItem> shop = ShopFactory.getShop(npcID);
        if (index < 0 || index >= shop.size()) return "No such item";
        return send(player, ShopBuyRequest.buy(player, npcID, index, shop.get(index).id,
                args.length > 2 ? Integer.parseInt(args[2]) : 1));
    }

    private static String sell(Player player, String[] args) {
        if (args.length < 3) return "shopsell <npc id> <bag: 0 equip, 1 item> <slot> [quantity]";
        int type = Integer.parseInt(args[1]), slot = Integer.parseInt(args[2]);
        Item item = player.getStorage().get(type == 0 ? StorageType.Equip : StorageType.Item)
                .findItem(i -> i.getInventorySlot() == slot).findFirst().orElse(null);
        if (item == null) return "That slot is empty";
        return send(player, ShopSellRequest.sell(player, Integer.parseInt(args[0]), Collections.singletonList(
                new ShopSellRequest.Line(type, slot, item.getId() & 0xFFFF,
                        args.length > 3 ? Integer.parseInt(args[3]) : item.getQuantity()))));
    }

    private static String send(Player player, EndianWriter w) {
        player.getUser().sendPacket(w);
        int result = w.array()[2];
        return result == 0 ? "OK, zed: " + player.getZed() : "Refused, result " + result;
    }
}
