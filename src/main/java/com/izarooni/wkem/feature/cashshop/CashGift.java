package com.izarooni.wkem.feature.cashshop;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * An item waiting in a player's gift box
 */
public class CashGift {

    public static final int PAGE_SIZE = 5;
    public static final byte FROM_PLAYER = 0, FROM_GM = 1; // [004CC920]

    public final int id;
    public final byte type;
    public final String sender;
    public final short itemID;
    public final int quantity;
    public final byte duration;
    public final int sentAt; // epoch seconds

    private CashGift(ResultSet rs) throws SQLException {
        id = rs.getInt("id");
        type = rs.getByte("type");
        sender = rs.getString("sender");
        itemID = rs.getShort("item_id");
        quantity = rs.getInt("quantity");
        duration = rs.getByte("duration");
        sentAt = rs.getInt("sent_at");
    }

    public static void insert(Connection con, int playerID, byte type, String sender, short itemID, int quantity, byte duration) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("insert into cash_gifts (player_id, type, sender, item_id, quantity, duration, sent_at) values (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setInt(1, playerID);
            ps.setByte(2, type);
            ps.setString(3, sender);
            ps.setShort(4, itemID);
            ps.setInt(5, quantity);
            ps.setByte(6, duration);
            ps.setInt(7, CashItem.now());
            ps.executeUpdate();
        }
    }

    /**
     * Newest first
     */
    public static List<CashGift> getPage(Connection con, int playerID, int page) throws SQLException {
        List<CashGift> gifts = new ArrayList<>(PAGE_SIZE);
        try (PreparedStatement ps = con.prepareStatement("select * from cash_gifts where player_id = ? order by id desc limit ? offset ?")) {
            ps.setInt(1, playerID);
            ps.setInt(2, PAGE_SIZE);
            ps.setInt(3, page * PAGE_SIZE);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) gifts.add(new CashGift(rs));
            }
        }
        return gifts;
    }

    /**
     * @return null if the player has no such gift
     */
    public static CashGift get(Connection con, int playerID, int id) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("select * from cash_gifts where player_id = ? and id = ?")) {
            ps.setInt(1, playerID);
            ps.setInt(2, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new CashGift(rs) : null;
            }
        }
    }

    /**
     * @return the page a gift is, or was, on
     */
    public static int getPageOf(Connection con, int playerID, int id) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("select count(*) from cash_gifts where player_id = ? and id > ?")) {
            ps.setInt(1, playerID);
            ps.setInt(2, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) / PAGE_SIZE;
            }
        }
    }

    /**
     * @return false if it was already taken
     */
    public boolean delete(Connection con) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("delete from cash_gifts where id = ?")) {
            ps.setInt(1, id);
            return ps.executeUpdate() == 1;
        }
    }
}
