package com.izarooni.wkem.feature.guild;

import com.izarooni.wkem.life.Player;

import java.time.LocalDate;

/**
 * Guarded by the lock of {@link Guilds}, except for the final fields
 */
class GuildMember {

    // strings 2249 to 2254
    static final int Initiate = 0, Member = 1, Veteran = 2, Elite = 3, Officer = 4, Master = 5;
    private static final String[] gradeNames = {"Initiate", "Member", "Veteran", "Elite", "Officer", "Master"};

    final Guild guild;
    final int playerID;
    final LocalDate joined;
    String name;
    int level;
    int job;
    int grade;
    String title = "";

    GuildMember(Guild guild, int playerID, LocalDate joined) {
        this.guild = guild;
        this.playerID = playerID;
        this.joined = joined;
    }

    GuildMember(Guild guild, Player player, int grade) {
        this(guild, player.getId(), LocalDate.now());
        this.grade = grade;
        name = player.getUsername();
        level = player.getLevel() & 0xFF;
        job = getJob(player);
    }

    @Override
    public String toString() {
        return String.format("%s (%s, level %d)", name, gradeNames[grade], level);
    }

    /**
     * The most advanced job, the only one the client shows [00501050]
     */
    static int getJob(Player player) {
        return getJob(player.getJob(), player.getJob2(), player.getJob3(), player.getJob4());
    }

    static int getJob(int job, int job2, int job3, int job4) {
        return job4 != 0 ? job4 : job3 != 0 ? job3 : job2 != 0 ? job2 : job;
    }
}
