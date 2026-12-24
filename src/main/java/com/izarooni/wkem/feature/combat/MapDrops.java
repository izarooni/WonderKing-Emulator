package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.server.world.Map;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Items on the ground of one map
 */
public class MapDrops {

    /**
     * Money is dropped as this item [0043D930]
     */
    public static final short MoneyItem = 435;

    static final int MaxDrops = 500; // size of the client's array [00443F30]
    private static final int DropsPerPacket = 50;
    // TODO placeholders; the client has no value for either
    private static final long LifetimeMillis = TimeUnit.SECONDS.toMillis(60);
    private static final int MaxPickupDistance = 1000;

    /**
     * Drops that a player may pick up for others
     */
    public interface LootRule {
        /**
         * @param ownerID who may pick it up first, or 0
         */
        boolean isShared(Player player, int ownerID);

        /**
         * @return who to give a shared drop to; the next one is only tried if the previous one has no space
         */
        List<Player> getReceivers(Player player);

        void onReceived(Player receiver, Drop drop);
    }

    private static volatile LootRule lootRule;

    public static class Drop {
        public final int index, ownerID, quantity, x, y;
        public final short itemID;
        private final Item item;
        private final long createdAt = System.currentTimeMillis();
        private final int ownerSeconds;
        private final AtomicBoolean taken = new AtomicBoolean();

        private Drop(int index, int ownerID, int ownerSeconds, Item item, int x, int y) {
            this.index = index;
            this.ownerID = ownerID;
            this.ownerSeconds = ownerSeconds;
            this.item = item;
            itemID = item.getId();
            quantity = item.getQuantity();
            this.x = x;
            this.y = y;
        }

        int getOwnerSecondsLeft() {
            long left = createdAt + ownerSeconds * 1000L - System.currentTimeMillis();
            return left <= 0 ? 0 : (int) ((left + 999) / 1000);
        }
    }

    private final Map map;
    private final ConcurrentHashMap<Integer, Drop> drops = new ConcurrentHashMap<>();
    private int nextIndex;

    public MapDrops(Map map) {
        this.map = map;
    }

    public static void setLootRule(LootRule rule) {
        lootRule = rule;
    }

    /**
     * @param ownerID      player ID, or 0 if anyone may pick it up
     * @param ownerSeconds at most 255
     * @param quantity     amount of money if the item is {@link #MoneyItem}
     * @return null if there are too many drops or the quantity can't be shown by the client
     */
    public Drop spawn(int ownerID, int ownerSeconds, short itemID, int quantity, int x, int y) {
        return spawn(ownerID, ownerSeconds, new Item(itemID, quantity), x, y);
    }

    /**
     * @param item keeps its stats until it's picked up; nothing else may use the object afterwards
     */
    public Drop spawn(int ownerID, int ownerSeconds, Item item, int x, int y) {
        int quantity = item.getQuantity();
        if (quantity < 1 || quantity > 0xFFFF || ownerSeconds < 0 || ownerSeconds > 0xFF) return null;
        Drop drop;
        synchronized (this) {
            if (drops.size() >= MaxDrops) return null;
            while (drops.containsKey(nextIndex)) nextIndex = (nextIndex + 1) % MaxDrops;
            drop = new Drop(nextIndex, ownerID, ownerSeconds, item, x, y);
            nextIndex = (nextIndex + 1) % MaxDrops;
            drops.put(drop.index, drop);
            map.sendPacket(CombatPackets.getItemSpawn(Collections.singletonList(drop)));
        }
        return drop;
    }

    /**
     * @return false if the drop stays where it is
     */
    public boolean pickup(Player player, int index) {
        Drop drop = drops.get(index);
        if (drop == null) return false;
        LootRule rule = lootRule;
        boolean shared = rule != null && rule.isShared(player, drop.ownerID);
        if (!shared && drop.ownerID != player.getId() && drop.getOwnerSecondsLeft() > 0) return false;
        if (Math.abs(player.getLocation().getX() - drop.x) > MaxPickupDistance) return false;
        // two players, or one player twice, can get here at once
        if (!drop.taken.compareAndSet(false, true)) return false;
        boolean given = false;
        Player receiver = player;
        try {
            if (shared) {
                receiver = giveShared(rule, player, drop);
                given = receiver != null;
            } else {
                given = PlayerItems.give(player, drop.item); // also knows the money item
            }
        } finally {
            if (!given) drop.taken.set(false);
        }
        if (given) {
            synchronized (this) {
                drops.remove(drop.index, drop);
                map.sendPacket(CombatPackets.getItemPickup(player, drop));
            }
            if (shared) rule.onReceived(receiver, drop);
        }
        return given;
    }

    /**
     * @return who got it, or null
     */
    private static Player giveShared(LootRule rule, Player player, Drop drop) {
        for (Player receiver : rule.getReceivers(player)) {
            // someone who isn't in the game anymore may already have been saved
            synchronized (PlayerGains.class) {
                if (receiver != player && Features.getOnlinePlayer(receiver.getId()) != receiver) continue;
                if (PlayerItems.give(receiver, drop.item)) return receiver;
            }
        }
        return null;
    }

    void expire() {
        long now = System.currentTimeMillis();
        for (Drop drop : drops.values()) {
            if (now - drop.createdAt >= LifetimeMillis && drop.taken.compareAndSet(false, true)) {
                synchronized (this) {
                    drops.remove(drop.index, drop);
                    map.sendPacket(CombatPackets.getItemDisappear(drop));
                }
            }
        }
    }

    /**
     * Show what's already on the ground to someone entering the map
     */
    public synchronized void show(User user) {
        List<Drop> all = new ArrayList<>(drops.values());
        for (int i = 0; i < all.size(); i += DropsPerPacket) {
            user.sendPacket(CombatPackets.getItemSpawn(all.subList(i, Math.min(all.size(), i + DropsPerPacket))));
        }
    }

    public int size() {
        return drops.size();
    }
}
