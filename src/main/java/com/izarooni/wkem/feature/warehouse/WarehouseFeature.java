package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.util.Trunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.ref.WeakReference;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The warehouse is shared by the characters of an account: deleting the last one says "all warehouse items will be
 * deleted as well" [0062B010].
 * <p>
 * Items leave the inventory and enter the warehouse in memory only. Both are written by the same transaction of
 * {@link Player#save(Connection)}, so after a crash or a failed save the database still has every item exactly once.
 * That needs {@link Player#save(Connection)} to hold the {@link PlayerGains} lock until it has committed.
 */
public class WarehouseFeature implements Feature {

    /**
     * The client asks for a "Warehouse Mission". Set to false once completing that quest calls
     * {@link #unlock(Player)}, characters that didn't complete it are then refused.
     */
    static boolean unlockedByDefault = true;

    interface ConnectionSource {
        Connection get() throws SQLException;
    }

    static ConnectionSource connections = Trunk::getConnection;

    private static final Logger LOGGER = LoggerFactory.getLogger(WarehouseFeature.class);

    private static class State {
        final int accountID;
        final Warehouse warehouse = new Warehouse();
        boolean unlocked;
        long version; // of the row the contents were loaded from or last saved to, 0 if there is none
        long savedRevision;
        // the last save, until it's known whether its transaction was committed
        long pendingVersion, pendingRevision;

        State(int accountID) {
            this.accountID = accountID;
        }

        boolean isUnlocked() {
            return unlocked || unlockedByDefault;
        }
    }

    private static class Row {
        int money;
        int bags = 1;
        long version;
        int lastPlayerID;
    }

    private static final Map<Player, State> states = Collections.synchronizedMap(new WeakHashMap<>());
    // account id -> the only online character that may use the warehouse
    private static final Map<Integer, WeakReference<Player>> users = new HashMap<>();

    @Override
    public void init() throws Exception {
        ItemRules.load();
        PacketOperations.Warehouse_Add_Item.handler = WarehouseAddRequest.class;
        PacketOperations.Warehouse_Remove_Item.handler = WarehouseRemoveRequest.class;
        PacketOperations.Warehouse_Move_Item.handler = WarehouseMoveRequest.class;
        PacketOperations.Unk0x0067.handler = WarehouseMoneyRequest.class;

        Commands.register("warehouse", "[list|refresh|unlock|bag]", WarehouseFeature::runCommand);
    }

    @Override
    public String[] migrations() {
        return new String[]{"db/warehouse.sql"};
    }

    // region persistence
    @Override
    public void load(Connection con, Player player) throws SQLException {
        int accountID;
        try (PreparedStatement ps = con.prepareStatement("select account_id from players where id = ?")) {
            ps.setInt(1, player.getId());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return;
                accountID = rs.getInt(1);
            }
        }
        State state = new State(accountID);
        try (PreparedStatement ps = con.prepareStatement("select 1 from feature_warehouse_player where player_id = ?")) {
            ps.setInt(1, player.getId());
            try (ResultSet rs = ps.executeQuery()) {
                state.unlocked = rs.next();
            }
        }
        loadContents(con, state, loadRow(con, accountID));
        states.put(player, state);
        mirrorBags(player, state.warehouse);
    }

    /**
     * Opcode 269 has the bags of the inventories and the warehouse; whoever sends it for the inventories reads them here
     */
    private static void mirrorBags(Player player, Warehouse warehouse) {
        player.getStorage().get(StorageType.Warehouse).setBags((byte) warehouse.getBags());
    }

    private static Row loadRow(Connection con, int accountID) throws SQLException {
        Row row = new Row();
        try (PreparedStatement ps = con.prepareStatement("select money, bags, version, last_player_id from feature_warehouse where account_id = ?")) {
            ps.setInt(1, accountID);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    row.money = rs.getInt(1);
                    row.bags = rs.getInt(2);
                    row.version = rs.getLong(3);
                    row.lastPlayerID = rs.getInt(4);
                }
            }
        }
        return row;
    }

    private static void loadContents(Connection con, State state, Row row) throws SQLException {
        TreeMap<Integer, Item> items = new TreeMap<>();
        try (PreparedStatement ps = con.prepareStatement("select slot, item_id, quantity, stats from feature_warehouse_item where account_id = ?")) {
            ps.setInt(1, state.accountID);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Item item = new Item(rs.getShort(2), rs.getInt(3));
                    WarehousePackets.setStats(item, rs.getBytes(4));
                    items.put(rs.getInt(1), item);
                }
            }
        }
        state.warehouse.reset(row.bags, row.money, items);
        state.version = row.version;
        state.savedRevision = state.warehouse.getRevision();
        state.pendingVersion = 0;
    }

    @Override
    public void save(Connection con, Player player) throws SQLException {
        State state = states.get(player);
        if (state == null) return; // a character that was just created
        if (!Thread.holdsLock(PlayerGains.class)) {
            // an item could have moved between writing the inventory and now
            throw new SQLException("Player#save must hold the PlayerGains lock until its transaction is committed");
        }
        Row row = loadRow(con, state.accountID);
        if (state.pendingVersion != 0) {
            if (row.version == state.pendingVersion) {
                state.version = state.pendingVersion;
                state.savedRevision = state.pendingRevision;
            }
            state.pendingVersion = 0;
        }
        boolean changed = state.warehouse.getRevision() != state.savedRevision;
        if (row.version != state.version && (changed || row.lastPlayerID == player.getId())) {
            // the inventory of this session is older than the warehouse; saving it would duplicate or lose items
            throw new SQLException("warehouse of account " + state.accountID + " was changed by another session of character " + row.lastPlayerID);
        }
        if (state.unlocked) {
            try (PreparedStatement ps = con.prepareStatement("merge into feature_warehouse_player key (player_id) values (?)")) {
                ps.setInt(1, player.getId());
                ps.executeUpdate();
            }
        }
        if (changed) saveContents(con, state, player, row.version == 0);
    }

    private static void saveContents(Connection con, State state, Player player, boolean insert) throws SQLException {
        Warehouse warehouse = state.warehouse;
        // random so a version that was rolled back can't be mistaken for one another session wrote
        long version = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String sql = insert
                ? "insert into feature_warehouse (money, bags, version, last_player_id, account_id) values (?, ?, ?, ?, ?)"
                : "update feature_warehouse set money = ?, bags = ?, version = ?, last_player_id = ? where account_id = ? and version = ?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, warehouse.getMoney());
            ps.setInt(2, warehouse.getBags());
            ps.setLong(3, version);
            ps.setInt(4, player.getId());
            ps.setInt(5, state.accountID);
            if (!insert) ps.setLong(6, state.version);
            if (ps.executeUpdate() != 1) {
                throw new SQLException("warehouse of account " + state.accountID + " was changed while saving");
            }
        }
        try (PreparedStatement ps = con.prepareStatement("delete from feature_warehouse_item where account_id = ?")) {
            ps.setInt(1, state.accountID);
            ps.executeUpdate();
        }
        if (!warehouse.getItems().isEmpty()) {
            try (PreparedStatement ps = con.prepareStatement("insert into feature_warehouse_item (account_id, slot, item_id, quantity, stats) values (?, ?, ?, ?, ?)")) {
                ps.setInt(1, state.accountID);
                for (Map.Entry<Integer, Item> e : warehouse.getItems().entrySet()) {
                    ps.setInt(2, e.getKey());
                    ps.setShort(3, e.getValue().getId());
                    ps.setInt(4, e.getValue().getQuantity());
                    ps.setBytes(5, WarehousePackets.getStats(e.getValue()));
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        }
        state.pendingVersion = version;
        state.pendingRevision = warehouse.getRevision();
    }

    /**
     * Call after deleting a character. The contents go with the last one.
     */
    public static void onPlayerDeleted(Connection con, int accountID) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("delete from feature_warehouse where account_id = ? and not exists (select 1 from players where account_id = ?)")) {
            ps.setInt(1, accountID);
            ps.setInt(2, accountID);
            ps.executeUpdate();
        }
    }
    // endregion

    private static boolean isOnline(Player player) {
        // a closed connection isn't enough: User#dispose clears the session after it has saved the player
        User user = player.getUser();
        return user != null && user.getPlayer() == player && user.getSession() != null;
    }

    /**
     * Must be called with the {@link PlayerGains} lock held
     *
     * @return the warehouse of the player, null if they may not use it right now
     */
    static Warehouse open(Player player) {
        State state = states.get(player);
        if (state == null || !state.isUnlocked()) return null;

        WeakReference<Player> reference = users.get(state.accountID);
        Player current = reference == null ? null : reference.get();
        if (current == player) return state.warehouse;
        if (current != null && isOnline(current)) {
            LOGGER.warn("{} can't use the warehouse while {} of the same account is online", player, current);
            return null;
        }

        // another character may have used it after this one was loaded
        try (Connection con = connections.get()) {
            Row row = loadRow(con, state.accountID);
            if (row.version != state.version && (state.pendingVersion == 0 || row.version != state.pendingVersion)) {
                if (row.lastPlayerID == player.getId() || state.warehouse.getRevision() != state.savedRevision) {
                    LOGGER.warn("{} has an outdated inventory and can't use the warehouse", player);
                    return null;
                }
                loadContents(con, state, row);
                mirrorBags(player, state.warehouse);
                sendContents(player, state.warehouse);
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to load the warehouse of {}", player, e);
            return null;
        }
        users.put(state.accountID, new WeakReference<>(player));
        return state.warehouse;
    }

    /**
     * Writes the warehouse into the player info packet, after the bags of the inventories
     */
    // [00446B10]
    public static void encodeGameEnter(EndianWriter w, Player player) {
        State state = states.get(player);
        synchronized (PlayerGains.class) {
            WarehousePackets.encodeGameEnter(w, state == null || !state.isUnlocked() ? null : state.warehouse);
        }
    }

    /**
     * Reward of the Warehouse Mission
     */
    public static void unlock(Player player) {
        synchronized (PlayerGains.class) {
            State state = states.get(player);
            if (state == null) return;
            state.unlocked = true;
            player.getUser().sendPacket(WarehousePackets.getUnlock());
            player.getUser().sendPacket(WarehousePackets.getBagCounts(player, state.warehouse));
            sendContents(player, state.warehouse);
        }
    }

    /**
     * Effect of the Bag Plus (WH) item. Take the item only if this returns true.
     *
     * @return false if the warehouse is locked, in use by another character or has the maximum number of bags
     */
    public static boolean addBag(Player player) {
        synchronized (PlayerGains.class) {
            Warehouse warehouse = open(player);
            if (warehouse == null || !warehouse.addBag()) return false;
            mirrorBags(player, warehouse);
            player.getUser().sendPacket(WarehousePackets.getBagCounts(player, warehouse));
            return true;
        }
    }

    private static void sendContents(Player player, Warehouse warehouse) {
        for (int bag = 0; bag < warehouse.getBags(); bag++) {
            player.getUser().sendPacket(WarehousePackets.getBag(warehouse, bag));
        }
        player.getUser().sendPacket(WarehousePackets.getMoney(player, warehouse));
    }

    private static String runCommand(Player player, String[] args) {
        String action = args.length == 0 ? "list" : args[args.length - 1].toLowerCase();
        if (action.equals("unlock")) {
            unlock(player);
            return "Warehouse unlocked";
        } else if (action.equals("bag")) {
            return addBag(player) ? "Warehouse bag added" : "Can't add a warehouse bag";
        }
        synchronized (PlayerGains.class) {
            Warehouse warehouse = open(player);
            if (warehouse == null) return "The warehouse is locked or used by another character";
            if (action.equals("refresh")) sendContents(player, warehouse);
            return WarehousePackets.describe(warehouse);
        }
    }
}
