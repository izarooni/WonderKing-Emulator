package com.izarooni.wkem.feature.guild;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;

class GuildTable {

    private static final Logger LOGGER = LoggerFactory.getLogger(GuildTable.class);

    private GuildTable() {
    }

    static Collection<Guild> load(Connection con) throws SQLException {
        LinkedHashMap<Integer, Guild> guilds = new LinkedHashMap<>();
        try (PreparedStatement ps = con.prepareStatement("select * from guilds order by id"); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Guild guild = new Guild(rs.getInt("id"), rs.getString("name"), rs.getDate("created").toLocalDate());
                guild.notice = rs.getString("notice");
                guild.mark = rs.getBytes("mark");
                guild.markVersion = rs.getInt("mark_version");
                guilds.put(guild.id, guild);
            }
        }
        try (PreparedStatement ps = con.prepareStatement("select m.*, p.username, p.level, p.job, j.job2, j.job3, j.job4 from guild_members m " +
                "join players p on p.id = m.player_id left join player_jobs j on j.player_id = m.player_id order by m.joined, m.player_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Guild guild = guilds.get(rs.getInt("guild_id"));
                GuildMember m = new GuildMember(guild, rs.getInt("player_id"), rs.getDate("joined").toLocalDate());
                m.name = rs.getString("username");
                m.level = rs.getInt("level");
                m.job = GuildMember.getJob(rs.getInt("job"), rs.getInt("job2"), rs.getInt("job3"), rs.getInt("job4"));
                m.grade = rs.getInt("grade");
                m.title = rs.getString("title");
                guild.members.add(m);
            }
        }
        // the server may have stopped between deleting a character and appointing the next master
        for (Guild guild : new ArrayList<>(guilds.values())) {
            if (guild.members.isEmpty()) {
                LOGGER.warn("Deleting {}, it has no members", guild);
                deleteGuild(con, guild);
                guilds.remove(guild.id);
            } else if (guild.getMaster() == null) {
                GuildMember successor = getSuccessor(guild);
                LOGGER.warn("{} has no master, appointing {}", guild, successor);
                successor.grade = GuildMember.Master;
                updateMember(con, successor);
            }
        }
        return guilds.values();
    }

    /**
     * @return the member of the highest grade, then level, then the oldest one; null if there are none
     */
    static GuildMember getSuccessor(Guild guild) {
        return guild.members.stream()
                .filter(m -> m.grade != GuildMember.Master)
                .min(Comparator.comparingInt((GuildMember m) -> -m.grade).thenComparingInt(m -> -m.level).thenComparing(m -> m.joined))
                .orElse(null);
    }

    /**
     * @return a guild without members
     */
    static Guild insertGuild(Connection con, String name) throws SQLException {
        LocalDate today = LocalDate.now();
        try (PreparedStatement ps = con.prepareStatement("insert into guilds (name, created) values (?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setDate(2, Date.valueOf(today));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return new Guild(rs.getInt(1), name, today);
            }
        }
    }

    static void deleteGuild(Connection con, Guild guild) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("delete from guilds where id = ?")) {
            ps.setInt(1, guild.id);
            ps.executeUpdate();
        }
    }

    static void updateGuild(Connection con, Guild guild, String notice, byte[] mark, int markVersion) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("update guilds set notice = ?, mark = ?, mark_version = ? where id = ?")) {
            ps.setString(1, notice);
            ps.setBytes(2, mark);
            ps.setInt(3, markVersion);
            ps.setInt(4, guild.id);
            ps.executeUpdate();
        }
    }

    static void insertMember(Connection con, GuildMember m) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("insert into guild_members (player_id, guild_id, grade, title, joined) values (?, ?, ?, ?, ?)")) {
            ps.setInt(1, m.playerID);
            ps.setInt(2, m.guild.id);
            ps.setInt(3, m.grade);
            ps.setString(4, m.title);
            ps.setDate(5, Date.valueOf(m.joined));
            ps.executeUpdate();
        }
    }

    static void deleteMember(Connection con, int playerID) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("delete from guild_members where player_id = ?")) {
            ps.setInt(1, playerID);
            ps.executeUpdate();
        }
    }

    private static void updateMember(Connection con, GuildMember m) throws SQLException {
        updateMember(con, m, m.grade, m.title);
    }

    static void updateMember(Connection con, GuildMember m, int grade, String title) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("update guild_members set grade = ?, title = ? where player_id = ?")) {
            ps.setInt(1, grade);
            ps.setString(2, title);
            ps.setInt(3, m.playerID);
            ps.executeUpdate();
        }
    }
}
