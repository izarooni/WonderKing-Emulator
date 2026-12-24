package com.izarooni.wkem.feature.console;

import com.izarooni.wkem.io.Config;
import com.izarooni.wkem.util.Trunk;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Decides which accounts may use commands. In order: the account's row in game_masters, the game_masters list in
 * server.ini, and finally the first account ever created unless first_account_gm is off.
 */
public class GameMasters {

    private GameMasters() {
    }

    public static boolean isGameMaster(int accountID) throws SQLException {
        return getReason(accountID) != null;
    }

    /**
     * @return why the account is a game master, or null if it is not
     */
    public static String getReason(int accountID) throws SQLException {
        try (Connection con = Trunk.getConnection();
             PreparedStatement ps = con.prepareStatement("select u.username, g.enabled, (select min(id) from users) first_id\n" +
                     "from users u left join game_masters g on g.account_id = u.id\n" +
                     "where u.id = ?")) {
            ps.setInt(1, accountID);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                boolean enabled = rs.getBoolean("enabled");
                if (!rs.wasNull()) return enabled ? "set with /gm" : null;
                if (Config.Console.GameMasters.contains(rs.getString("username").toLowerCase())) return "server.ini";
                if (Config.Console.FirstAccountGameMaster && rs.getInt("first_id") == accountID) return "first account";
                return null;
            }
        }
    }

    /**
     * @param enabled null to go back to the default
     */
    public static void set(int accountID, Boolean enabled) throws SQLException {
        try (Connection con = Trunk.getConnection()) {
            if (enabled == null) {
                try (PreparedStatement ps = con.prepareStatement("delete from game_masters where account_id = ?")) {
                    ps.setInt(1, accountID);
                    ps.executeUpdate();
                }
                return;
            }
            try (PreparedStatement ps = con.prepareStatement("merge into game_masters (account_id, enabled) key (account_id) values (?, ?)")) {
                ps.setInt(1, accountID);
                ps.setBoolean(2, enabled);
                ps.executeUpdate();
            }
        }
    }

    /**
     * @return account that owns the character, or -1
     */
    public static int findAccount(String playerName) throws SQLException {
        try (Connection con = Trunk.getConnection();
             PreparedStatement ps = con.prepareStatement("select account_id from players where lower(username) = lower(?)")) {
            ps.setString(1, playerName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }
}
