package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.server.world.Channel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Guarded by {@link Parties#lock}
 */
class Party {

    /** loot modes, strings 3291 and 3292 */
    static final int LootBasic = 0, LootInOrder = 1;
    /** what party points become, strings 3294 and 3295 */
    static final int PayExp = 0, PayZed = 1;

    /** the values the clients of the party have been told */
    static class Member {
        final Player player;
        int level, mapID, jobs, hp, maxHp, mp, maxMp;

        Member(Player player) {
            this.player = player;
            refresh();
        }

        static int getJobs(Player p) {
            return p.getJob() & 0xFF | (p.getJob2() & 0xFF) << 8 | (p.getJob3() & 0xFF) << 16 | (p.getJob4() & 0xFF) << 24;
        }

        boolean isHealthChanged() {
            return hp != DynamicStats.limit(player.getHp()) || maxHp != DynamicStats.limit(player.getMaxHp())
                    || mp != DynamicStats.limit(player.getMp()) || maxMp != DynamicStats.limit(player.getMaxMp());
        }

        void refresh() {
            level = player.getLevel();
            mapID = player.getMapId();
            jobs = getJobs(player);
            hp = DynamicStats.limit(player.getHp());
            maxHp = DynamicStats.limit(player.getMaxHp());
            mp = DynamicStats.limit(player.getMp());
            maxMp = DynamicStats.limit(player.getMaxMp());
        }
    }

    static class Vote {
        /** see {@link PartyPackets#getVoteStart} */
        final int kind;
        /** who is going to be expelled, or null */
        final Player target;
        final Set<Player> yes = new HashSet<>(), no = new HashSet<>();
        final long expires = System.currentTimeMillis() + PartyRules.AnswerMillis;

        Vote(int kind, Player target) {
            this.kind = kind;
            this.target = target;
        }
    }

    final Channel channel;
    /** the leader is always the first one */
    final List<Member> members = new ArrayList<>(PartyRules.MaxMembers);
    int lootMode, payment;
    int points;
    /** drops given to members in turn so far */
    int lootCount;
    Vote vote;
    /** who was asked to become the leader, or null */
    Player nextLeader;
    long nextLeaderExpires;

    Party(Player leader, int lootMode, int payment) {
        channel = leader.getUser().getChannel();
        members.add(new Member(leader));
        this.lootMode = lootMode;
        this.payment = payment;
    }

    Player getLeader() {
        return members.get(0).player;
    }

    Member find(Player player) {
        for (Member m : members) {
            if (m.player == player) return m;
        }
        return null;
    }

    Player find(String name) {
        for (Member m : members) {
            if (m.player.getUsername().equals(name)) return m.player;
        }
        return null;
    }

    Player find(int playerID) {
        for (Member m : members) {
            if (m.player.getId() == playerID) return m.player;
        }
        return null;
    }

    int getTotalLevel() {
        int total = 0;
        for (Member m : members) total += m.player.getLevel();
        return total;
    }

    boolean isFull() {
        return members.size() >= PartyRules.MaxMembers;
    }
}
