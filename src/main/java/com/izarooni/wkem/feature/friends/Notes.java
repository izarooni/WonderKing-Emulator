package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.util.Trunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * The message box: "You can save up to 91 messages. Messages are automatically deleted after 30 days." When it's full
 * the oldest one goes. They are only in the database.
 */
class Notes {

    static class Note {
        final int id;
        final String sender, text;
        final LocalDate date;
        final boolean read;

        private Note(ResultSet rs) throws SQLException {
            id = rs.getInt("id");
            sender = rs.getString("sender_name");
            text = rs.getString("text");
            date = Instant.ofEpochMilli(rs.getLong("sent_at")).atZone(ZoneId.systemDefault()).toLocalDate();
            read = rs.getBoolean("is_read");
        }

        String getPreview() {
            String s = text.trim().replace('\n', ' ');
            return s.length() > 25 ? s.substring(0, 25) : s;
        }
    }

    static final int MaxNotes = NotePackets.PageSize * NotePackets.Pages;
    private static final long MaxAge = 30L * 24 * 60 * 60 * 1000;

    private static final Logger LOGGER = LoggerFactory.getLogger(Notes.class);

    private Notes() {
    }

    /**
     * @return a result of {@link NotePackets}
     */
    static int send(Player player, String name, String[] lines) {
        for (int i = 0; i < lines.length; i++) {
            lines[i] = FriendPackets.cleanText(lines[i], NotePackets.LineLength - 1);
        }
        String text = String.join("\n", lines);
        if (text.trim().isEmpty() || lines.length > NotePackets.MaxLines) return NotePackets.Failed;

        try (Connection con = Trunk.getConnection()) {
            FriendInfo receiver = Friends.find(con, name);
            if (receiver == null) return NotePackets.UnknownName;
            if (GameOptions.isRefused(con, receiver.id, GameOptions.RefuseMessages)) return NotePackets.RefusesMessages;
            try (PreparedStatement ps = con.prepareStatement("insert into feature_note (receiver_id, sender_name, sent_at, text) values (?, ?, ?, ?)")) {
                ps.setInt(1, receiver.id);
                ps.setString(2, player.getUsername());
                ps.setLong(3, System.currentTimeMillis());
                ps.setString(4, text);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = con.prepareStatement("delete from feature_note where receiver_id = ? and (sent_at < ?\n" +
                    "or id not in (select id from feature_note where receiver_id = ? order by id desc limit " + MaxNotes + "))")) {
                ps.setInt(1, receiver.id);
                ps.setLong(2, System.currentTimeMillis() - MaxAge);
                ps.setInt(3, receiver.id);
                ps.executeUpdate();
            }
            return NotePackets.Sent;
        } catch (SQLException e) {
            LOGGER.error("Failed to send a message from {} to '{}'", player, name, e);
            return NotePackets.Failed;
        }
    }

    /**
     * @param page from 0, newest first
     */
    static List<Note> list(Player player, int page) throws SQLException {
        List<Note> notes = new ArrayList<>();
        try (Connection con = Trunk.getConnection();
             PreparedStatement ps = con.prepareStatement("select * from feature_note where receiver_id = ? and sent_at >= ? order by id desc limit ? offset ?")) {
            ps.setInt(1, player.getId());
            ps.setLong(2, System.currentTimeMillis() - MaxAge);
            ps.setInt(3, NotePackets.PageSize);
            ps.setInt(4, page * NotePackets.PageSize);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) notes.add(new Note(rs));
            }
        }
        return notes;
    }

    /**
     * @return the lines, null if the player has no such message
     */
    static String[] read(Player player, int id) throws SQLException {
        try (Connection con = Trunk.getConnection()) {
            String text;
            try (PreparedStatement ps = con.prepareStatement("select text from feature_note where id = ? and receiver_id = ?")) {
                ps.setInt(1, id);
                ps.setInt(2, player.getId());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    text = rs.getString(1);
                }
            }
            try (PreparedStatement ps = con.prepareStatement("update feature_note set is_read = true where id = ?")) {
                ps.setInt(1, id);
                ps.executeUpdate();
            }
            return text.split("\n", -1);
        }
    }

    /**
     * @return false if none of them is a message of the player
     */
    static boolean delete(Player player, int[] ids) throws SQLException {
        int deleted = 0;
        try (Connection con = Trunk.getConnection();
             PreparedStatement ps = con.prepareStatement("delete from feature_note where id = ? and receiver_id = ?")) {
            ps.setInt(2, player.getId());
            for (int id : ids) {
                ps.setInt(1, id);
                deleted += ps.executeUpdate();
            }
        }
        return deleted > 0;
    }
}
