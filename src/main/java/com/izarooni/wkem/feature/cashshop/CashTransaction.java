package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The cash items and balance of one player while they are being changed. Created by {@link CashShop#execute}, which holds
 * the account's lock and either writes every change or none.
 */
public class CashTransaction {

    private static final Logger LOGGER = LoggerFactory.getLogger(CashTransaction.class);

    public static final byte BAGS = 5; // the most the client can show [004D2AB0]
    public static final short CAPACITY = 20 * BAGS;
    public static final int EQUIP_SLOTS = 20;

    private final Connection con;
    private final User user;
    private final int accountID, playerID;
    private final int now;
    private int balance, points;
    private boolean balanceChanged;
    private final TreeMap<Byte, CashItem> inventory, equipped;
    private final TreeSet<Byte> changedInventory = new TreeSet<>(), changedEquipped = new TreeSet<>();
    private final List<Runnable> tasks = new ArrayList<>(2);

    CashTransaction(Connection con, Player player) throws SQLException {
        this.con = con;
        user = player.getUser();
        accountID = user.getId();
        playerID = player.getId();
        now = CashItem.now();
        try (PreparedStatement ps = con.prepareStatement("select balance, points from cash_accounts where account_id = ?")) {
            ps.setInt(1, accountID);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    balance = rs.getInt("balance");
                    points = rs.getInt("points");
                }
            }
        }
        inventory = loadItems(con, playerID, false);
        equipped = loadItems(con, playerID, true);
    }

    static TreeMap<Byte, CashItem> loadItems(Connection con, int playerID, boolean equipped) throws SQLException {
        TreeMap<Byte, CashItem> items = new TreeMap<>();
        try (PreparedStatement ps = con.prepareStatement("select * from cash_items where player_id = ? and equipped = ?")) {
            ps.setInt(1, playerID);
            ps.setBoolean(2, equipped);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    short itemID = rs.getShort("item_id");
                    if (!CashCatalogue.isCash(itemID)) {
                        LOGGER.warn("player {} has an invalid cash item {}", playerID, itemID);
                        continue;
                    }
                    CashItem item = new CashItem(itemID, rs.getInt("quantity"), rs.getByte("duration"), rs.getInt("start_time"));
                    item.setInventorySlot(rs.getByte("slot"));
                    items.put(item.getInventorySlot(), item);
                }
            }
        }
        return items;
    }

    public Connection getConnection() {
        return con;
    }

    public int getAccountID() {
        return accountID;
    }

    public int getNow() {
        return now;
    }

    public int getBalance() {
        return balance;
    }

    public int getPoints() {
        return points;
    }

    /**
     * @return false, changing nothing, if a balance would be negative or overflow
     */
    public boolean gain(int balance, int points) {
        long b = (long) this.balance + balance, p = (long) this.points + points;
        if (b < 0 || b > Integer.MAX_VALUE || p < 0 || p > Integer.MAX_VALUE) return false;
        this.balance = (int) b;
        this.points = (int) p;
        balanceChanged = true;
        return true;
    }

    public Collection<CashItem> getInventory() {
        return inventory.values();
    }

    public Collection<CashItem> getEquipped() {
        return equipped.values();
    }

    /**
     * @return null unless that exact item is in the slot
     */
    public CashItem find(byte slot, short itemID) {
        CashItem item = inventory.get(slot);
        return item == null || item.getId() != itemID ? null : item;
    }

    public CashItem getItem(byte slot) {
        return inventory.get(slot);
    }

    public CashItem getEquip(byte slot) {
        return equipped.get(slot);
    }

    public int getFreeSlots() {
        return CAPACITY - inventory.size();
    }

    /**
     * @return -1 if the inventory is full
     */
    public byte getFirstFreeSlot() {
        for (byte i = 0; i < CAPACITY; i++) {
            if (!inventory.containsKey(i)) return i;
        }
        return -1;
    }

    /**
     * Puts a new item in the first free slot. Check {@link #getFreeSlots()} first
     */
    public CashItem add(short itemID, int quantity, byte duration) {
        byte slot = getFirstFreeSlot();
        if (slot < 0) throw new IllegalStateException("cash inventory is full");
        CashItem item = new CashItem(itemID, quantity, duration, now);
        setItem(slot, item);
        return item;
    }

    /**
     * @param item null to empty the slot
     */
    public void setItem(byte slot, CashItem item) {
        if (slot < 0 || slot >= CAPACITY) throw new IndexOutOfBoundsException("cash inventory slot " + slot);
        set(inventory, changedInventory, slot, item);
    }

    /**
     * @param item null to empty the slot
     */
    public void setEquip(byte slot, CashItem item) {
        if (slot < 0 || slot >= EQUIP_SLOTS) throw new IndexOutOfBoundsException("cash equip slot " + slot);
        set(equipped, changedEquipped, slot, item);
    }

    private static void set(TreeMap<Byte, CashItem> items, TreeSet<Byte> changed, byte slot, CashItem item) {
        if (item == null) {
            items.remove(slot);
        } else {
            if (item.getQuantity() < 1 || item.getQuantity() > 0xFFFF) {
                throw new IllegalArgumentException("invalid quantity " + item.getQuantity());
            }
            item.setInventorySlot(slot);
            items.put(slot, item);
        }
        changed.add(slot);
    }

    /**
     * Takes some of the stack in a slot
     */
    public void consume(CashItem item, int quantity) {
        if (quantity < 1 || quantity > item.getQuantity()) throw new IllegalArgumentException("invalid quantity " + quantity);
        int left = item.getQuantity() - quantity;
        setItem(item.getInventorySlot(), left == 0 ? null : new CashItem(item, left));
    }

    /**
     * @param packet sent only once every change is written
     */
    public void send(EndianWriter packet) {
        after(() -> user.sendPacket(packet));
    }

    /**
     * Before anything that was added with {@link #send} or {@link #after}
     */
    void sendFirst(EndianWriter packet) {
        tasks.add(0, () -> user.sendPacket(packet));
    }

    /**
     * @param task run only once every change is written
     */
    public void after(Runnable task) {
        tasks.add(task);
    }

    /**
     * Inventory slots changed so far, in order
     */
    public Collection<Byte> getChangedSlots() {
        return new ArrayList<>(changedInventory);
    }

    /**
     * @return true if there were any
     */
    boolean removeExpired() {
        List<Byte> slots = new ArrayList<>(), equips = new ArrayList<>();
        inventory.values().stream().filter(i -> i.isExpired(now)).forEach(i -> slots.add(i.getInventorySlot()));
        equipped.values().stream().filter(i -> i.isExpired(now)).forEach(i -> equips.add(i.getInventorySlot()));
        slots.forEach(s -> setItem(s, null));
        equips.forEach(s -> setEquip(s, null));
        if (!slots.isEmpty()) send(CashPacketCreator.getExpiredItems(slots));
        if (!equips.isEmpty()) send(CashPacketCreator.getExpiredEquips(equips));
        return !slots.isEmpty() || !equips.isEmpty();
    }

    /**
     * @return true if equipment changed
     */
    boolean commit() throws SQLException {
        if (balanceChanged) {
            try (PreparedStatement ps = con.prepareStatement("merge into cash_accounts (account_id, balance, points) values (?, ?, ?)")) {
                ps.setInt(1, accountID);
                ps.setInt(2, balance);
                ps.setInt(3, points);
                ps.executeUpdate();
            }
        }
        write(false, inventory, changedInventory);
        write(true, equipped, changedEquipped);
        con.commit();

        boolean avatar = !changedEquipped.isEmpty();
        balanceChanged = false;
        changedInventory.clear();
        changedEquipped.clear();
        return avatar;
    }

    void runTasks() {
        List<Runnable> run = new ArrayList<>(tasks);
        tasks.clear();
        run.forEach(Runnable::run);
    }

    private void write(boolean equipped, TreeMap<Byte, CashItem> items, TreeSet<Byte> changed) throws SQLException {
        if (changed.isEmpty()) return;
        try (PreparedStatement ps = con.prepareStatement("delete from cash_items where player_id = ? and equipped = ? and slot = ?")) {
            ps.setInt(1, playerID);
            ps.setBoolean(2, equipped);
            for (byte slot : changed) {
                ps.setByte(3, slot);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = con.prepareStatement("insert into cash_items (player_id, equipped, slot, item_id, quantity, duration, start_time) values (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setInt(1, playerID);
            ps.setBoolean(2, equipped);
            for (byte slot : changed) {
                CashItem item = items.get(slot);
                if (item == null) continue;
                ps.setByte(3, slot);
                ps.setShort(4, item.getId());
                ps.setInt(5, item.getQuantity());
                ps.setByte(6, item.getDuration());
                ps.setInt(7, item.getStartTime());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
