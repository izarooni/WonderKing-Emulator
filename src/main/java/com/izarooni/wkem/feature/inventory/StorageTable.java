package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.ItemStats;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Persistence of every {@link Storage} of a player, except for cash items: those belong to the cash shop feature
 */
public class StorageTable {

    private static final Logger LOGGER = LoggerFactory.getLogger(StorageTable.class);
    /** storage_type of rows that are left alone because they can't be shown to the player */
    private static final String Parked = "Parked";
    /** the client keeps 20 equipped items [00446B10] */
    private static final int EquippedSlots = 20;

    private StorageTable() {
    }

    public static void load(Connection con, Player player) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("select storage_type, bags from storage_bags where player_id = ?")) {
            ps.setInt(1, player.getId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    StorageType type = typeOf(rs.getString("storage_type"));
                    byte bags = rs.getByte("bags");
                    if (type != null && !isCash(type) && bags >= 1 && bags <= Storage.MaxBags) player.getStorage().get(type).setBags(bags);
                }
            }
        }
        // rows that say where they belong go first so that older ones can't take their slot
        try (PreparedStatement ps = con.prepareStatement("select s._rowid_ as row_id, s.* from storage s where player_id = ? " +
                "order by case when storage_type is null or storage_type = 'Parked' then 1 else 0 end, inventory_slot, s._rowid_")) {
            ps.setInt(1, player.getId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String type = rs.getString("storage_type");
                    StorageType stored = place(player, rs, type);
                    if (stored == null && !Parked.equals(type)) {
                        LOGGER.warn("item {} of {} is kept in the database only", rs.getShort("item_id"), player);
                        setType(con, rs.getLong("row_id"), Parked);
                    } else if (stored != null && Parked.equals(type)) {
                        setType(con, rs.getLong("row_id"), stored.name());
                    }
                }
            }
        }
    }

    private static boolean isCash(StorageType type) {
        return type == StorageType.Cash || type == StorageType.EquippedCash;
    }

    private static StorageType typeOf(String name) {
        for (StorageType type : StorageType.values()) {
            if (type.name().equals(name)) return type;
        }
        return null;
    }

    private static void setType(Connection con, long row, String type) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("update storage set storage_type = ? where _rowid_ = ?")) {
            ps.setString(1, type);
            ps.setLong(2, row);
            ps.executeUpdate();
        }
    }

    /**
     * @return the storage the item was put in or null if there is no place for it
     */
    private static StorageType place(Player player, ResultSet rs, String typeName) throws SQLException {
        short id = rs.getShort("item_id");
        int quantity = rs.getInt("quantity");
        TemplateItem template = ItemFactory.getBaseItem(id);
        if (template == null || quantity < 1) return null;

        Item item = new Item(id, quantity);
        ItemStats stats = item.getStats();
        stats.setLevel(rs.getByte("item_level"));
        stats.setRarity(rs.getByte("rarity"));
        for (int i = 0; i < 3; i++) {
            stats.setAddOption(i, rs.getByte("add_option" + (i + 1)));
            stats.setOption(i, rs.getShort("option" + (i + 1)));
        }

        StorageType type = typeOf(typeName);
        if (type == null && !Parked.equals(typeName) && template.slotNo > 0) {
            // before the column existed everything was loaded as an equipped item. This includes the hair and eyes of
            // new characters, which are cash items but don't belong in EquippedCash
            type = StorageType.Equipped;
        }
        if (type == StorageType.Equipped) {
            Storage storage = player.getStorage().get(type);
            if (template.slotNo > 0 && template.slotNo < EquippedSlots && storage.getItem((int) template.slotNo) == null) {
                storage.equipItem(item);
                return type;
            }
            type = null;
        }
        byte slot = rs.getByte("inventory_slot");
        if (type == null) {
            type = Item.getHomeStorage(template);
            slot = -1;
        }
        if (isCash(type)) return null; // would be replaced and lost
        Storage storage = player.getStorage().get(type);
        if (slot < 0 || slot >= storage.getCapacity() || storage.getItem(slot) != null) {
            slot = storage.getFirstAvailableSlot();
        }
        if (slot < 0) return null;
        storage.putItem(slot, item);
        return type;
    }

    /**
     * Runs inside the transaction of the caller, which holds the lock of PlayerGains
     */
    public static void save(Connection con, Player player) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("delete from storage where player_id = ? and (storage_type is null or storage_type <> 'Parked')")) {
            ps.setInt(1, player.getId());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = con.prepareStatement("insert into storage (player_id, item_id, quantity, inventory_slot, " +
                "storage_type, item_level, rarity, add_option1, add_option2, add_option3, option1, option2, option3) " +
                "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            boolean any = false;
            for (Storage storage : player.getStorage().values()) {
                if (isCash(storage.getType())) continue;
                for (Item i : storage.getItems()) {
                    ItemStats s = i.getStats();
                    ps.setInt(1, player.getId());
                    ps.setShort(2, i.getId());
                    ps.setInt(3, i.getQuantity());
                    ps.setByte(4, i.getInventorySlot());
                    ps.setString(5, storage.getType().name());
                    ps.setByte(6, s.getLevel());
                    ps.setByte(7, s.getRarity());
                    for (int n = 0; n < 3; n++) {
                        ps.setByte(8 + n, s.getAddOption(n));
                        ps.setShort(11 + n, s.getOption(n));
                    }
                    ps.addBatch();
                    any = true;
                }
            }
            if (any) ps.executeBatch();
        }
        try (PreparedStatement ps = con.prepareStatement("merge into storage_bags (player_id, storage_type, bags) key (player_id, storage_type) values (?, ?, ?)")) {
            for (Storage storage : player.getStorage().values()) {
                if (isCash(storage.getType())) continue;
                ps.setInt(1, player.getId());
                ps.setString(2, storage.getType().name());
                ps.setByte(3, storage.getBags());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
