package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.server.world.Channel;

import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * What the friend window shows about a character, at the time this was created
 */
class FriendInfo {

    static final String Columns = "p.id, p.username, p.level, p.map_id, p.job, j.job2, j.job3, j.job4";

    final int id;
    final String name;
    final boolean online;
    final int channelID, job, level, mapID;

    FriendInfo(Player player) {
        id = player.getId();
        name = player.getUsername();
        online = true;
        Channel channel = player.getUser().getChannel(); // null if the connection has just ended
        channelID = channel == null ? 0 : channel.getId();
        job = getHighestJob(player.getJob(), player.getJob2(), player.getJob3(), player.getJob4());
        level = player.getLevel();
        mapID = player.getMapId();
    }

    /**
     * @param rs has the {@link #Columns}
     */
    FriendInfo(ResultSet rs) throws SQLException {
        id = rs.getInt("id");
        name = rs.getString("username");
        online = false;
        channelID = 0;
        job = getHighestJob(rs.getInt("job"), rs.getInt("job2"), rs.getInt("job3"), rs.getInt("job4"));
        level = rs.getInt("level");
        mapID = rs.getInt("map_id");
    }

    private FriendInfo(FriendInfo info) {
        id = info.id;
        name = info.name;
        online = false;
        channelID = 0;
        job = info.job;
        level = info.level;
        mapID = info.mapID;
    }

    FriendInfo toOffline() {
        return new FriendInfo(this);
    }

    // the window has room for one name of a class [00416160]
    private static int getHighestJob(int... jobs) {
        for (int i = jobs.length - 1; i > 0; i--) {
            if (jobs[i] != 0) return jobs[i];
        }
        return jobs[0];
    }
}
