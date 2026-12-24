package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.scheduler.TaskExecutor;
import com.izarooni.wkem.server.Server;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.service.Backbone;
import com.izarooni.wkem.util.Trunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.Charset;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Collections;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.*;

/**
 * Item Mall, cash inventory and gift box. The currency is an integer per account that is granted by a command.
 */
public class CashShopFeature implements Feature {

    private static final Logger LOGGER = LoggerFactory.getLogger(CashShopFeature.class);
    private static final Charset CODE_PAGE = Charset.forName("Windows-1252");
    private static final int MEGAPHONE_LENGTH = 196; // the client's buffer is 200 bytes [004D2EA0]

    @Override
    public String[] migrations() {
        return new String[]{"db/cashshop.sql"};
    }

    @Override
    public void init() throws Exception {
        CashCatalogue.load();

        PacketOperations.CashshopEnter.handler = CashShopTransferRequest.class;
        PacketOperations.CashBuyItem.handler = CashBuyRequest.class;
        PacketOperations.Unk0x0100.handler = CashGiftRequest.class;
        PacketOperations.Unk0x0114.handler = CashGiftNameRequest.class;
        PacketOperations.GiftBox.handler = CashGiftPageRequest.class;
        PacketOperations.ReceiveGift.handler = CashGiftReceiveRequest.class;
        PacketOperations.CashInventory.handler = CashInventoryRequest.class;
        PacketOperations.CashEquip.handler = CashEquipRequest.class;
        PacketOperations.CashUnequip.handler = CashUnequipRequest.class;
        PacketOperations.CashMove.handler = CashItemMoveRequest.class;
        PacketOperations.CashItemUse.handler = CashItemUseRequest.class;
        PacketOperations.Unk0x0108.handler = CashPackageOpenRequest.class;
        PacketOperations.Unk0x013A.handler = CashCouponRequest.class;
        if (PacketOperations.Unk0x00BA.handler == null) {
            PacketOperations.Unk0x00BA.handler = ServerClockRequest.class;
        }

        CashShop.registerUse(Item.Type.Item_Chest.Id, CashShopFeature::openChest);
        CashShop.registerUse(Item.Type.Server_Mic.Id, (p, i, r, t) -> useMegaphone(p, i, r, t, 0));
        CashShop.registerUse(Item.Type.Channel_Mic.Id, (p, i, r, t) -> useMegaphone(p, i, r, t, 1));
        CashShop.registerUse(Item.Type.Special_Mic.Id, (p, i, r, t) -> useMegaphone(p, i, r, t, 2));

        CashShop.registerUse(Item.Type.Dont_Lose_EXP_If_Has.Id, GuardianStone::use);

        registerCommands();
        TaskExecutor.executeRepeating(CashShopFeature::removeExpired, 30000, 30000);
    }

    @Override
    public void load(Connection con, Player player) throws SQLException {
        int now = CashItem.now();
        player.getStorage().put(StorageType.Cash, view(StorageType.Cash, CashTransaction.loadItems(con, player.getId(), false).values(), now));
        player.getStorage().put(StorageType.EquippedCash, view(StorageType.EquippedCash, CashTransaction.loadItems(con, player.getId(), true).values(), now));
    }

    @Override
    public void onGameEnter(Player player) {
        TaskExecutor.executeAsynchronously(() -> LevelGifts.update(player, true));
    }

    private static CashStorage view(StorageType type, Collection<CashItem> items, int now) {
        // expired items are deleted by the next transaction
        return new CashStorage(type, items.stream().filter(i -> !i.isExpired(now)).collect(Collectors.toList()));
    }

    /**
     * The chest is replaced by its content, which the client reveals in the same slot
     */
    // [004D2C70]
    private static int openChest(Player player, CashItem item, EndianReader reader, CashTransaction t) {
        CashProduct product = CashCatalogue.get(item.getId());
        if (product == null || product.rewards.isEmpty()) return NotAvailable;
        CashProduct.Content reward = product.pickReward(ThreadLocalRandom.current().nextDouble());
        if (item.getQuantity() > 1) {
            if (t.getFreeSlots() < 1) return TryAgainLater;
            t.consume(item, 1);
            t.add(reward.itemID, reward.quantity, reward.duration);
        } else {
            t.setItem(item.getInventorySlot(), new CashItem(reward.itemID, reward.quantity, reward.duration, t.getNow()));
        }
        return Ok;
    }

    /**
     * @param kind which of these the client shows in which color is inferred from the order of its dialogs [00510570]
     */
    // [005E9390]
    private static int useMegaphone(Player player, CashItem item, EndianReader reader, CashTransaction t, int kind) {
        int length = Byte.toUnsignedInt(reader.readByte());
        if (length > reader.available()) return Error;
        String text = reader.readAsciiString(length);
        String prefix = player.getUsername() + " : ";
        if (text.startsWith(prefix)) text = text.substring(prefix.length());
        // the client writes the name itself, so don't trust it
        text = text.replaceAll("\\p{Cntrl}", "").trim();
        if (text.isEmpty()) return Error;
        String message = prefix + text;
        if (message.getBytes(CODE_PAGE).length > MEGAPHONE_LENGTH) message = message.substring(0, MEGAPHONE_LENGTH);

        t.consume(item, 1);
        final String announcement = message;
        t.after(() -> announce(player.getUser().getChannel(), kind, announcement, item.getId()));
        return Ok;
    }

    private static void announce(Channel channel, int kind, String message, short itemID) {
        Collection<Channel> channels = Collections.singletonList(channel);
        if (kind != 1 && channel.getServerId() < Backbone.getServers().size()) {
            channels = Backbone.getServers().get(channel.getServerId()).getChannels();
        }
        for (Channel c : channels) {
            c.getUsers().filter(u -> u != null && u.getSession() != null)
                    .forEach(u -> u.sendPacket(getMegaphone(kind, message, itemID)));
        }
    }

    private static void removeExpired() {
        try {
            int now = CashItem.now();
            for (Server server : Backbone.getServers()) {
                for (Channel channel : server.getChannels()) {
                    for (Player player : channel.getPlayers().values()) {
                        // while in the Item Mall the client would show the message over it
                        if (!CashShop.isInside(player) && hasExpired(player, now)) CashShop.execute(player, t -> Ok);
                    }
                }
            }
        } catch (RuntimeException e) {
            // an exception would end the repeating task
            LOGGER.error("Failed to remove expired cash items", e);
        }
    }

    static boolean hasExpired(Player player, int now) {
        return player.getStorage().get(StorageType.Cash).findItem(i -> i instanceof CashItem && ((CashItem) i).isExpired(now)).findAny().isPresent()
                || player.getStorage().get(StorageType.EquippedCash).findItem(i -> i instanceof CashItem && ((CashItem) i).isExpired(now)).findAny().isPresent();
    }

    private static int argument(String[] args, int index, int fallback) {
        return args.length > index ? Integer.parseInt(args[index]) : fallback;
    }

    private static void registerCommands() {
        Commands.register("cash", "cash <amount> [points]", (player, args) -> {
            int balance = argument(args, 0, 0), points = argument(args, 1, 0);
            String[] result = {"balance would be out of range"};
            CashShop.execute(player, t -> {
                if (!t.gain(balance, points)) return NotEnoughCash;
                t.send(getInventory(t));
                result[0] = String.format("balance %d, points %d", t.getBalance(), t.getPoints());
                return Ok;
            });
            return result[0];
        });
        Commands.register("cashitem", "cashitem <item id> [quantity] [duration 0-8]", (player, args) -> {
            boolean given = CashShop.giveItem(player, (short) argument(args, 0, 0), argument(args, 1, 1), (byte) argument(args, 2, 0));
            return given ? "ok" : "no space or not a cash item";
        });
        Commands.register("cashgift", "cashgift <item id> [quantity] [duration 0-8], puts a gift in your own gift box", (player, args) -> {
            short itemID = (short) argument(args, 0, 0);
            int quantity = argument(args, 1, 1);
            byte duration = (byte) argument(args, 2, 0);
            if (!CashCatalogue.isCash(itemID) || quantity < 1 || quantity > 0xFFFF || !CashItem.isDuration(duration)) {
                return "not a cash item";
            }
            try (Connection con = Trunk.getConnection()) {
                CashGift.insert(con, player.getId(), CashGift.FROM_GM, "GM", itemID, quantity, duration);
            }
            CashShop.alertGift(player.getId());
            return "ok";
        });
        Commands.register("coupon", "coupon <XXXX-XXXX-XXXX-XXXX> <item id, or 0 for balance> <amount> [uses]", (player, args) -> {
            if (args.length < 3 || !CashCouponRequest.isCode(args[0])) return "invalid coupon number";
            short itemID = Short.parseShort(args[1]);
            int amount = Integer.parseInt(args[2]);
            // the client is told the balance as an uint16
            if (itemID != 0 && !CashCatalogue.isCash(itemID) || amount < 1 || amount > 0xFFFF) return "invalid item or amount";
            try (Connection con = Trunk.getConnection();
                 PreparedStatement ps = con.prepareStatement("insert into cash_coupons (code, item_id, amount, duration, uses_left) values (?, ?, ?, 0, ?)")) {
                ps.setString(1, args[0]);
                ps.setShort(2, itemID);
                ps.setInt(3, amount);
                ps.setInt(4, argument(args, 3, 1));
                ps.executeUpdate();
            }
            return "ok";
        });
        Commands.register("itemmall", "itemmall, enters or leaves the Item Mall", (player, args) -> {
            if (CashShop.isInside(player)) CashShop.leave(player);
            else CashShop.enter(player);
            return "ok";
        });
    }
}
