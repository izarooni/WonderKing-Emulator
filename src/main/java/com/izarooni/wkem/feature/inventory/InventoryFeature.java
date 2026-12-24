package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.stream.Collectors;

/**
 * Items themselves are loaded and saved by {@link StorageTable}, which {@link Player} uses directly so that they are
 * always written together with the money. The tables are part of db/init.sql
 */
public class InventoryFeature implements Feature {

    @Override
    public void init() throws Exception {
        ItemUse.load();

        // move, equip and unequip already have handlers
        PacketOperations.Item_Drop.handler = ItemDropRequest.class;
        PacketOperations.Inventory_Update.handler = ItemUseRequest.class;
        PacketOperations.Unk0x00EA.handler = ItemDestroyRequest.class;

        Commands.register("takeitem", "takeitem <id> [quantity]", (player, args) -> {
            int quantity = args.length > 1 ? Integer.parseInt(args[1]) : 1;
            return PlayerGains.takeItem(player, Short.parseShort(args[0]), quantity) ? "ok" : "not enough items";
        });
        Commands.register("finditem", "finditem <name>", (player, args) ->
                ItemFactory.findItems(java.util.regex.Pattern.quote(String.join(" ", args))).limit(10)
                        .map(t -> t.id + " " + t.name).collect(Collectors.joining(", ")));
        Commands.register("zed", "zed <amount>", (player, args) ->
                PlayerGains.gainZed(player, Integer.parseInt(args[0])) ? "you have " + player.getZed() : "not possible");
        Commands.register("sort", "sort", (player, args) -> {
            PlayerItems.sort(player, StorageType.Equip);
            PlayerItems.sort(player, StorageType.Item);
            return "ok";
        });
        Commands.register("addbag", "addbag <equip|item>", (player, args) -> {
            StorageType type = args[0].equalsIgnoreCase("equip") ? StorageType.Equip : StorageType.Item;
            return PlayerItems.addBag(player, type) ? "ok" : "no more bags";
        });
    }
}
