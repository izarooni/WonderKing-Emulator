package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.util.Trunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Friendships are mutual: both agree to it and either one ends it for both. They are written to the database at once,
 * the lists of online players are copies.
 * <p>
 * The lock of this class comes after every other one. Nothing here waits for a user, a player or their items.
 */
public class Friends {

    private static final Logger LOGGER = LoggerFactory.getLogger(Friends.class);

    /**
     * The window of the client closes by itself after 300 frames without sending an answer [0050B0F0]
     */
    static long requestTimeout = 30000;

    private static final Map<Integer, FriendList> lists = new HashMap<>();

    private Friends() {
    }

    // region online status
    static synchronized void enter(Player player) {
        FriendList list = new FriendList(player);
        try (Connection con = Trunk.getConnection()) {
            for (FriendInfo info : load(con, player.getId())) {
                FriendList other = lists.get(info.id);
                list.add(other == null ? info : new FriendInfo(other.player));
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to load the friends of {}", player, e);
            return; // without a list nothing can be changed by mistake
        }
        lists.put(player.getId(), list);
        if (list.getFriends().isEmpty()) return;

        list.send(FriendPackets.getList(list.getFriends()));
        FriendInfo self = new FriendInfo(player);
        for (Friend friend : list.getFriends()) {
            list.send(FriendPackets.getInfo(friend.slot, friend.info));
            FriendList other = lists.get(friend.info.id);
            Friend row = other == null ? null : other.get(self.id);
            if (row == null) continue;
            row.info = self;
            other.send(FriendPackets.getStatus(self));
            other.send(FriendPackets.getInfo(row.slot, self));
        }
    }

    static synchronized void leave(Player player) {
        FriendList list = lists.get(player.getId());
        if (list == null || list.player != player) return;
        lists.remove(player.getId());

        FriendInfo self = new FriendInfo(player).toOffline();
        for (Friend friend : list.getFriends()) {
            FriendList other = lists.get(friend.info.id);
            Friend row = other == null ? null : other.get(self.id);
            if (row == null) continue;
            row.info = self;
            other.send(FriendPackets.getStatus(self));
        }
    }

    /**
     * Another map or channel; also called before {@link #enter}
     */
    static synchronized void moved(Player player) {
        FriendList list = lists.get(player.getId());
        if (list == null || list.player != player) return;
        FriendInfo self = new FriendInfo(player);
        for (Friend friend : list.getFriends()) {
            FriendList other = lists.get(friend.info.id);
            Friend row = other == null ? null : other.get(self.id);
            if (row == null) continue;
            row.info = self;
            other.send(FriendPackets.getInfo(row.slot, self));
        }
    }

    /**
     * The client clears class, level and map of a row before it asks
     */
    static synchronized void sendInfo(Player player, int slot) {
        FriendList list = getList(player);
        Friend friend = list == null ? null : list.findSlot(slot);
        if (friend == null) return;
        FriendList other = lists.get(friend.info.id);
        if (other != null) friend.info = new FriendInfo(other.player);
        list.send(FriendPackets.getInfo(slot, friend.info));
    }
    // endregion

    /**
     * Asks another player
     */
    static synchronized void request(Player player, String name) {
        FriendList list = getList(player);
        if (list == null || name.isEmpty()) return;

        Player target = findOnline(name);
        FriendList other = target == null || target == player ? null : getList(target);
        if (other == null) {
            list.send(FriendPackets.getResult(FriendPackets.NotConnected, name));
            return;
        }
        name = target.getUsername();
        if (list.get(target.getId()) != null) {
            list.send(FriendPackets.getResult(FriendPackets.AlreadyFriend, name));
        } else if (list.isFull()) {
            list.send(FriendPackets.getResult(FriendPackets.ListFull, name));
        } else if (takeRequest(list, target.getId()) != null) {
            accept(list, other); // they asked each other
        } else if (GameOptions.isRefused(target, GameOptions.RefuseFriends) || other.isFull()) {
            // the client has no text for the full list of someone else
            list.send(FriendPackets.getResult(FriendPackets.RefusesAll, name));
        } else {
            long now = System.currentTimeMillis();
            other.requests.values().removeIf(r -> r.expiresAt <= now);
            FriendList.Request pending = other.requests.get(player.getId());
            if (pending != null && pending.sender == list) return; // the window is still open
            other.requests.put(player.getId(), new FriendList.Request(list, now + requestTimeout));
            other.send(FriendPackets.getRequest(player.getUsername()));
        }
    }

    static synchronized void answer(Player player, String name, boolean accepted) {
        FriendList list = getList(player);
        if (list == null) return;
        FriendList sender = null;
        for (FriendList.Request r : list.requests.values()) {
            if (r.sender.player.getUsername().equals(name)) sender = r.sender;
        }
        if (sender == null) {
            LOGGER.warn("{} answered a request that '{}' has not sent", player, name);
            return;
        }
        FriendList.Request request = takeRequest(list, sender.player.getId());
        if (request == null) { // expired, or they have left
            if (accepted) list.send(FriendPackets.getResult(FriendPackets.NotConnected, name));
        } else if (accepted) {
            accept(sender, list);
        } else {
            sender.send(FriendPackets.getResult(FriendPackets.Refused, player.getUsername()));
        }
    }

    /**
     * @return null if the player didn't ask, too long ago or in an earlier session
     */
    private static FriendList.Request takeRequest(FriendList list, int senderID) {
        FriendList.Request request = list.requests.remove(senderID);
        if (request == null || request.expiresAt <= System.currentTimeMillis()) return null;
        return lists.get(senderID) == request.sender ? request : null;
    }

    private static void accept(FriendList sender, FriendList target) {
        String senderName = sender.player.getUsername(), targetName = target.player.getUsername();
        if (sender.get(target.player.getId()) != null) {
            target.send(FriendPackets.getResult(FriendPackets.AlreadyFriend, senderName));
            return;
        }
        if (sender.isFull() || target.isFull()) { // since the request was sent
            FriendList full = sender.isFull() ? sender : target, other = full == sender ? target : sender;
            full.send(FriendPackets.getResult(FriendPackets.ListFull, other.player.getUsername()));
            other.send(FriendPackets.getResult(other.isFull() ? FriendPackets.ListFull : FriendPackets.RefusesAll, full.player.getUsername()));
            return;
        }
        try (Connection con = Trunk.getConnection()) {
            insert(con, sender.player.getId(), target.player.getId());
        } catch (SQLException e) {
            LOGGER.error("Failed to make friends of {} and {}", sender.player, target.player, e);
            sender.send(FriendPackets.getResult(FriendPackets.NotConnected, targetName));
            target.send(FriendPackets.getResult(FriendPackets.NotConnected, senderName));
            return;
        }
        add(sender, new FriendInfo(target.player));
        add(target, new FriendInfo(sender.player));
    }

    private static void add(FriendList list, FriendInfo info) {
        Friend friend = list.add(info);
        list.send(FriendPackets.getList(list.getFriends()));
        list.send(FriendPackets.getInfo(friend.slot, info));
        list.send(FriendPackets.getResult(FriendPackets.Accepted, info.name));
    }

    /**
     * @return false if there is no such friend
     */
    static synchronized boolean delete(Player player, int slot) {
        FriendList list = getList(player);
        Friend friend = list == null ? null : list.findSlot(slot);
        if (friend == null) return false;
        try (Connection con = Trunk.getConnection();
             PreparedStatement ps = con.prepareStatement("delete from feature_friend where player_a = ? and player_b = ?")) {
            ps.setInt(1, Math.min(player.getId(), friend.info.id));
            ps.setInt(2, Math.max(player.getId(), friend.info.id));
            ps.executeUpdate();
        } catch (SQLException e) {
            LOGGER.error("Failed to delete friend {} of {}", friend.info.name, player, e);
            return false;
        }
        remove(list, friend.info.id);
        remove(lists.get(friend.info.id), player.getId());
        return true;
    }

    private static void remove(FriendList list, int playerID) {
        Friend friend = list == null ? null : list.remove(playerID);
        if (friend != null) list.send(FriendPackets.getDelete(friend.slot));
    }

    /**
     * Call after deleting a character. The database has already removed its friendships, see friends.sql
     */
    static synchronized void playerDeleted(int playerID) {
        lists.remove(playerID);
        for (FriendList list : lists.values()) {
            list.requests.remove(playerID);
            remove(list, playerID);
        }
    }

    /**
     * Without asking, for tests. The other one may be offline.
     *
     * @return what happened
     */
    static synchronized String befriend(Player player, String name) throws SQLException {
        FriendList list = getList(player);
        if (list == null) return "You have no friend list";
        try (Connection con = Trunk.getConnection()) {
            FriendInfo info = find(con, name);
            if (info == null) return "No character is called '" + name + "'";
            if (info.id == player.getId()) return "That's you";
            if (list.get(info.id) != null) return info.name + " is already your friend";
            if (list.isFull()) return "Your friend list is full";
            if (load(con, info.id).size() >= FriendList.MaxFriends) return "The friend list of " + info.name + " is full";
            insert(con, player.getId(), info.id);
            FriendList other = lists.get(info.id);
            add(list, other == null ? info : new FriendInfo(other.player));
            if (other != null) add(other, new FriendInfo(player));
            return info.name + " is now your friend";
        }
    }

    static synchronized String describe(Player player) {
        FriendList list = getList(player);
        if (list == null || list.getFriends().isEmpty()) return "You have no friends";
        StringBuilder sb = new StringBuilder();
        for (Friend f : list.getFriends()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(f.info.name).append(" level ").append(f.info.level);
            if (f.info.online) sb.append(", channel ").append(f.info.channelID + 1).append(", map ").append(f.info.mapID);
            else sb.append(", offline");
        }
        return sb.toString();
    }

    static synchronized int findSlot(Player player, String name) {
        FriendList list = getList(player);
        if (list == null) return -1;
        for (Friend f : list.getFriends()) {
            if (f.info.name.equalsIgnoreCase(name)) return f.slot;
        }
        return -1;
    }

    private static FriendList getList(Player player) {
        FriendList list = lists.get(player.getId());
        return list == null || list.player != player ? null : list;
    }

    /**
     * There can be two characters whose names only differ in case
     */
    static Player findOnline(String name) {
        for (Player player : Features.getOnlinePlayers()) {
            if (player.getUsername().equals(name)) return player;
        }
        return Features.getOnlinePlayer(name);
    }

    // region database
    private static List<FriendInfo> load(Connection con, int playerID) throws SQLException {
        List<FriendInfo> friends = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement("select " + FriendInfo.Columns + " from feature_friend f\n" +
                "join players p on p.id = case when f.player_a = ? then f.player_b else f.player_a end\n" +
                "left join player_jobs j on j.player_id = p.id\n" +
                "where f.player_a = ? or f.player_b = ?\n" +
                "order by f.created_at, p.id limit " + FriendList.MaxFriends)) {
            for (int i = 1; i <= 3; i++) ps.setInt(i, playerID);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) friends.add(new FriendInfo(rs));
            }
        }
        return friends;
    }

    private static void insert(Connection con, int id, int otherID) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("insert into feature_friend (player_a, player_b, created_at) values (?, ?, ?)")) {
            ps.setInt(1, Math.min(id, otherID));
            ps.setInt(2, Math.max(id, otherID));
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }

    /**
     * @return a character by name, null if there is none
     */
    static FriendInfo find(Connection con, String name) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("select " + FriendInfo.Columns + " from players p\n" +
                "left join player_jobs j on j.player_id = p.id\n" +
                "where lower(p.username) = lower(?) order by case when p.username = ? then 0 else 1 end, p.id limit 1")) {
            ps.setString(1, name);
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new FriendInfo(rs) : null;
            }
        }
    }
    // endregion
}
