package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.util.Trunk;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The option window. The client only stores what is refused, it's up to the server to refuse it.
 */
// [00615B40] writes them in this order, [00615570] places the check boxes on the picture with their names
public class GameOptions {

    static final int Size = 10;

    // 0 - volume of the music, 1 - of the sound effects, both from 0 to 4
    public static final int RefuseWhispers = 2;
    public static final int RefuseParty = 3;
    public static final int RefuseFriends = 4;
    public static final int RefuseTrade = 5;
    public static final int RefuseQuestAlerts = 6;
    public static final int RefuseMessages = 7;
    public static final int RefusePvP = 8;
    // 9 - a check box without a name

    private static final Map<Player, byte[]> options = Collections.synchronizedMap(new WeakHashMap<>());

    private GameOptions() {
    }

    /**
     * @param option one of the constants of this class
     */
    public static boolean isRefused(Player player, int option) {
        byte[] b = options.get(player);
        return b != null && b[option] != 0;
    }

    /**
     * For characters that may be offline
     */
    static boolean isRefused(Connection con, int playerID, int option) throws SQLException {
        byte[] b = load(con, playerID);
        return b != null && b[option] != 0;
    }

    static void load(Connection con, Player player) throws SQLException {
        byte[] b = load(con, player.getId());
        if (b != null) options.put(player, b);
    }

    private static byte[] load(Connection con, int playerID) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("select options from feature_game_options where player_id = ?")) {
            ps.setInt(1, playerID);
            try (ResultSet rs = ps.executeQuery()) {
                byte[] b = rs.next() ? rs.getBytes(1) : null;
                return b == null || b.length != Size ? null : b;
            }
        }
    }

    static void set(Player player, byte[] b) throws SQLException {
        try (Connection con = Trunk.getConnection();
             PreparedStatement ps = con.prepareStatement("merge into feature_game_options (player_id, options) key (player_id) values (?, ?)")) {
            ps.setInt(1, player.getId());
            ps.setBytes(2, b);
            ps.executeUpdate();
        }
        options.put(player, b);
    }

    /**
     * Nothing is sent to someone who never changed an option, the client has its own defaults
     */
    static void send(Player player) {
        byte[] b = options.get(player);
        if (b != null) player.getUser().sendPacket(FriendPackets.getGameOptions(b));
    }
}
