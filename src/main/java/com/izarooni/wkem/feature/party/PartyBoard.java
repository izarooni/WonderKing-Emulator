package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Players looking for a party. A post disappears when its owner leaves the game or can't invite anyone anymore. Guarded
 * by {@link Parties#lock}
 */
class PartyBoard {

    /** results of a new post [004CB640] */
    static final int Posted = 0, AlreadyPosted = 1, TooManyPosts = 2, NotLeader = 3, PartyFull = 4;
    /** results of changing or deleting a post [004CB830] [004CB940] */
    static final int Changed = 0, NoPost = 1;
    /** posts per page [0053CCF0] */
    static final int PageSize = 10;
    // TODO placeholder; the client only knows that there is a maximum
    private static final int MaxPosts = 200;
    /** for {@link #list} */
    static final int AnyType = 0, Solo = 1;

    private static class Post {
        final int id;
        final Player player;
        String text;

        Post(int id, Player player, String text) {
            this.id = id;
            this.player = player;
            this.text = text;
        }
    }

    // player id -> post, oldest first
    private static final LinkedHashMap<Integer, Post> posts = new LinkedHashMap<>();
    private static int lastID;

    private PartyBoard() {
    }

    static void add(Player player, String text) {
        synchronized (Parties.lock) {
            Party party = Parties.get(player);
            int result = Posted;
            if (Features.getOnlinePlayer(player.getId()) != player) return;
            if (posts.containsKey(player.getId())) result = AlreadyPosted;
            else if (party != null && party.getLeader() != player) result = NotLeader;
            else if (party != null && party.isFull()) result = PartyFull;
            else if (posts.size() >= MaxPosts) result = TooManyPosts;
            else posts.put(player.getId(), new Post(++lastID, player, text));
            Parties.send(player, PartyPackets.getBoardResult(PacketOperations.Unk0x00F4, result)); // 244
        }
    }

    static void change(Player player, String text) {
        synchronized (Parties.lock) {
            Post post = posts.get(player.getId());
            if (post != null) post.text = text;
            Parties.send(player, PartyPackets.getBoardResult(PacketOperations.Unk0x00F6, post == null ? NoPost : Changed)); // 246
        }
    }

    static void delete(Player player) {
        synchronized (Parties.lock) {
            boolean deleted = posts.remove(player.getId()) != null;
            Parties.send(player, PartyPackets.getBoardResult(PacketOperations.Unk0x00F5, deleted ? Changed : NoPost)); // 245
        }
    }

    /**
     * Without telling the player
     */
    static void remove(Player player) {
        posts.remove(player.getId());
    }

    static void onJoin(Party party, Player player) {
        remove(player);
        if (party.isFull()) remove(party.getLeader());
    }

    static void onLeaderChanged(Party party) {
        for (Party.Member m : party.members) {
            if (m.player != party.getLeader()) remove(m.player);
        }
    }

    static boolean hasPost(Player player) {
        synchronized (Parties.lock) {
            return posts.containsKey(player.getId());
        }
    }

    /**
     * Shows a page of the posts of the player's channel; nobody can join a party in another one
     *
     * @param mapID    0 for any
     * @param maxLevel 0 for any level
     */
    static void list(Player player, int page, int type, int mapID, int minLevel, int maxLevel) {
        synchronized (Parties.lock) {
            List<PartyPackets.BoardEntry> entries = new ArrayList<>();
            int skip = page * PageSize;
            for (Post post : posts.values()) {
                Player owner = post.player;
                Party party = Parties.get(owner);
                int members = party == null ? 1 : party.members.size();
                if (owner.getUser().getChannel() != player.getUser().getChannel()) continue;
                if (type != AnyType && (type == Solo) != (members == 1)) continue;
                if (mapID != 0 && owner.getMapId() != mapID) continue;
                if (maxLevel != 0 && (owner.getLevel() < minLevel || owner.getLevel() > maxLevel)) continue;
                if (skip-- > 0) continue;

                PartyPackets.BoardEntry e = new PartyPackets.BoardEntry();
                e.id = post.id;
                e.members = members;
                e.job = getLastJob(owner);
                e.mapID = owner.getMapId();
                e.level = owner.getLevel();
                e.text = post.text;
                e.username = owner.getUsername();
                entries.add(e);
                if (entries.size() == PageSize) break;
            }
            Parties.send(player, PartyPackets.getBoard(entries.isEmpty() ? 0 : page, entries));
        }
    }

    private static int getLastJob(Player p) {
        return p.getJob4() != 0 ? p.getJob4() : p.getJob3() != 0 ? p.getJob3() : p.getJob2() != 0 ? p.getJob2() : p.getJob();
    }

    static void showMembers(Player player, int postID) {
        synchronized (Parties.lock) {
            Party party = null;
            for (Post post : posts.values()) {
                if (post.id == postID) party = Parties.get(post.player);
            }
            Parties.send(player, PartyPackets.getBoardMembers(party));
        }
    }
}
