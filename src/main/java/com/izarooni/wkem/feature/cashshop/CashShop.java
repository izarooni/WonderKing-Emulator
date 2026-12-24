package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.scheduler.TaskExecutor;
import com.izarooni.wkem.server.Server;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.service.Backbone;
import com.izarooni.wkem.util.Trunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NoSpace;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Entry points of the Item Mall for the packet handlers and other features
 */
public class CashShop {

    public interface Work {
        /**
         * @return {@link CashPacketCreator#Ok} to keep the changes, anything else to undo them
         */
        int run(CashTransaction t) throws SQLException;
    }

    /**
     * The map the client shows the Item Mall in
     */
    // [0059D6F0]
    public static final short MAP_ID = 999;

    private static final Logger LOGGER = LoggerFactory.getLogger(CashShop.class);
    private static final ConcurrentHashMap<Integer, Object> locks = new ConcurrentHashMap<>();
    private static final HashMap<Integer, CashItemUse> uses = new HashMap<>();

    private CashShop() {
    }

    /**
     * Reads the player's cash items and balance from the database, changes them and writes them back, one at a time per
     * account. The database is the only authority, so nothing is lost if the player is never saved.
     *
     * @return the result of the work, or {@link CashPacketCreator#Error} if it failed
     */
    public static int execute(Player player, Work work) {
        if (player.getUser() == null) return Error;
        // PlayerGains comes before every other lock; its callers may already hold it when they give a cash item
        synchronized (PlayerGains.class) {
            return executeLocked(player, work);
        }
    }

    private static int executeLocked(Player player, Work work) {
        synchronized (locks.computeIfAbsent(player.getUser().getId(), i -> new Object())) {
            try (Connection con = Trunk.getConnection()) {
                con.setAutoCommit(false);
                try {
                    CashTransaction t = new CashTransaction(con, player);
                    if (t.removeExpired()) finish(player, t);

                    int status = work.run(t);
                    if (status == Ok) {
                        finish(player, t);
                    } else {
                        con.rollback();
                    }
                    return status;
                } catch (SQLException | RuntimeException e) {
                    con.rollback();
                    throw e;
                }
            } catch (SQLException | RuntimeException e) {
                LOGGER.error("cash transaction of {} failed", player, e);
                return Error;
            }
        }
    }

    private static void finish(Player player, CashTransaction t) throws SQLException {
        boolean avatar = t.commit();
        player.getStorage().put(StorageType.Cash, new CashStorage(StorageType.Cash, t.getInventory()));
        player.getStorage().put(StorageType.EquippedCash, new CashStorage(StorageType.EquippedCash, t.getEquipped()));
        try {
            t.runTasks();
            if (avatar) PlayerItems.equippedChanged(player); // cash equipment has stats too
        } catch (RuntimeException e) {
            // already committed, so the caller must not report a failure
            LOGGER.error("failed to announce a cash transaction of {}", player, e);
        }
    }

    /**
     * Gives cash items without payment
     *
     * @return false, changing nothing, if there is no space or it isn't a cash item
     */
    public static boolean giveItem(Player player, short itemID, int quantity, byte duration) {
        if (!CashCatalogue.isCash(itemID) || quantity < 1 || quantity > 0xFFFF || !CashItem.isDuration(duration)) return false;
        return Ok == execute(player, t -> {
            if (t.getFreeSlots() < getSlotCount(itemID, quantity)) return NoSpace;
            int max = new Item(itemID).getMaxStack();
            for (int left = quantity; left > 0; left -= max) {
                t.add(itemID, Math.min(left, max), duration);
            }
            t.send(CashPacketCreator.getUpdate(t, t.getChangedSlots()));
            return Ok;
        });
    }

    private static int getSlotCount(short itemID, int quantity) {
        int max = new Item(itemID).getMaxStack();
        return (int) (((long) quantity + max - 1) / max);
    }

    /**
     * @return true if {@link #giveItem} would find enough space
     */
    public static boolean canHold(Player player, short itemID, int quantity) {
        Storage storage = player.getStorage().get(StorageType.Cash);
        return storage.getCapacity() - storage.getItems().size() >= getSlotCount(itemID, quantity);
    }

    /**
     * Puts the gifts for reaching a level in the player's gift box
     */
    public static void onLevelUp(Player player) {
        // the caller holds the lock of the player, which comes after the database
        TaskExecutor.executeAsynchronously(() -> LevelGifts.update(player, false));
    }

    /**
     * Tells a player, if they are in the game, that something is in their gift box
     */
    static void alertGift(int playerID) {
        for (Server server : Backbone.getServers()) {
            for (Channel channel : server.getChannels()) {
                Player player = channel.getPlayers().get(playerID);
                if (player != null && player.getUser() != null) player.getUser().sendPacket(CashPacketCreator.getGiftAlert());
            }
        }
    }

    /**
     * Takes from any slot of the cash inventory
     *
     * @return false, changing nothing, if the player has fewer than the quantity
     */
    public static boolean takeItem(Player player, short itemID, int quantity) {
        return quantity > 0 && Ok == execute(player, t -> {
            int left = quantity;
            for (CashItem item : new ArrayList<>(t.getInventory())) {
                if (item.getId() != itemID || left < 1) continue;
                int n = Math.min(left, item.getQuantity());
                t.consume(item, n);
                left -= n;
            }
            if (left > 0) return Error;
            t.send(CashPacketCreator.getUpdate(t, t.getChangedSlots()));
            return Ok;
        });
    }

    /**
     * Takes from a cash inventory slot, for features where a cash item is the price of something else
     *
     * @return false, changing nothing, if the slot doesn't hold that many of the item
     */
    public static boolean takeItem(Player player, byte slot, short itemID, int quantity) {
        return Ok == execute(player, t -> {
            CashItem item = t.find(slot, itemID);
            if (item == null || quantity < 1 || quantity > item.getQuantity()) return Error;
            t.consume(item, quantity);
            t.send(CashPacketCreator.getUpdate(t, t.getChangedSlots()));
            return Ok;
        });
    }

    /**
     * Call from {@link com.izarooni.wkem.feature.Feature#init}
     */
    public static synchronized void registerUse(int itemType, CashItemUse use) {
        if (uses.putIfAbsent(itemType, use) != null) {
            throw new IllegalArgumentException("duplicate use of cash item type " + itemType);
        }
    }

    static synchronized CashItemUse getUse(int itemType) {
        return uses.get(itemType);
    }

    public static boolean isInside(Player player) {
        Map map = player.getMap();
        return map != null && map.getId() == MAP_ID;
    }

    /**
     * The player leaves their map but {@link Player#getMapId()} still names it, for {@link #leave} or their next login
     */
    public static void enter(Player player) {
        User user = player.getUser();
        Map map = player.getMap();
        if (map == null || isInside(player) || player.getHp() < 1) {
            user.sendPacket(CashPacketCreator.getMapTransferDenied());
            return;
        }
        int status = execute(player, t -> {
            t.after(() -> {
                synchronized (player) {
                    map.removeEntity(player);
                    player.setMap(user.getChannel().getMap(MAP_ID));
                }
                user.sendPacket(CashPacketCreator.getInventory(t));
                user.sendPacket(CashPacketCreator.getShopEnter());
            });
            return Ok;
        });
        if (status != Ok) user.sendPacket(CashPacketCreator.getMapTransferDenied());
    }

    public static void leave(Player player) {
        if (isInside(player)) {
            // someone moved here like to any other map would otherwise never get out
            int mapID = player.getMapId() == MAP_ID ? 301 : player.getMapId();
            player.getUser().getChannel().getMap(mapID).addEntity(player);
        }
    }
}
