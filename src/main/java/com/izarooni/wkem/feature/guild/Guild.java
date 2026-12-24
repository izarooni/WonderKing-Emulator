package com.izarooni.wkem.feature.guild;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Guarded by the lock of {@link Guilds}, except for the final fields
 */
class Guild {

    /** size of the client's member list [004C9160] */
    static final int MaxMembers = 100;

    final int id;
    final String name;
    final LocalDate created;
    final List<GuildMember> members = new ArrayList<>();
    String notice = "";
    byte[] mark; // zlib, 16x16 pixels of 16 bits
    int markVersion;

    Guild(int id, String name, LocalDate created) {
        this.id = id;
        this.name = name;
        this.created = created;
    }

    @Override
    public String toString() {
        return String.format("Guild{id=%d, name='%s', members=%d}", id, name, members.size());
    }

    GuildMember getMaster() {
        for (GuildMember m : members) {
            if (m.grade == GuildMember.Master) return m;
        }
        return null;
    }

    GuildMember findMember(String username) {
        for (GuildMember m : members) {
            if (m.name.equalsIgnoreCase(username)) return m;
        }
        return null;
    }

    /**
     * Half of the master's level [005068D0]
     */
    int getCapacity() {
        GuildMember master = getMaster();
        return master == null ? 0 : getCapacity(master.level);
    }

    static int getCapacity(int masterLevel) {
        return Math.min(MaxMembers, masterLevel / 2);
    }
}
