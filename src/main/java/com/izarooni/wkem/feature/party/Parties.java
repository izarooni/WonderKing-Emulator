package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.scheduler.TaskExecutor;
import com.izarooni.wkem.server.world.Map;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Everything that changes a party. Parties only exist in memory and only have members who are in the game: the client
 * leaves its party before it quits, forgets it on the way to the character selection and can't show a member as offline.
 */
public class Parties {

    /** no other lock is taken while holding this one; it may be taken while holding any other */
    static final Object lock = new Object();

    static class Invitation {
        final Player inviter, target;
        /** if the inviter asked the target to join through the party board */
        final boolean request;
        final int lootMode, payment;
        final long expires = System.currentTimeMillis() + PartyRules.AnswerMillis;

        Invitation(Player inviter, Player target, boolean request, int lootMode, int payment) {
            this.inviter = inviter;
            this.target = target;
            this.request = request;
            this.lootMode = lootMode;
            this.payment = payment;
        }
    }

    /** something to pay once {@link #lock} is released */
    private static class Payment {
        final Player player;
        final long exp;
        final int zed;
        /** if the player is leaving the game on this thread, and is saved later */
        final boolean leaving;
        /** if the experience is for killing an npc */
        final boolean hunting;

        Payment(Player player, long exp, int zed, boolean leaving) {
            this(player, exp, zed, leaving, false);
        }

        Payment(Player player, long exp, int zed, boolean leaving, boolean hunting) {
            this.player = player;
            this.exp = exp;
            this.zed = zed;
            this.leaving = leaving;
            this.hunting = hunting;
        }
    }

    // player id -> party
    private static final ConcurrentHashMap<Integer, Party> parties = new ConcurrentHashMap<>();
    // id of the invited player, who can only see one invitation at a time
    private static final HashMap<Integer, Invitation> invitations = new HashMap<>();
    // players who were told that they left a party since they entered their map
    private static final Set<Integer> left = new HashSet<>();

    private static volatile Predicate<Player> refusesInvitations = player -> false;

    private Parties() {
    }

    /**
     * @param refuses if the player doesn't want to be asked by anyone
     */
    public static void setRefusesInvitations(Predicate<Player> refuses) {
        refusesInvitations = refuses;
    }

    public static boolean isSameParty(Player a, Player b) {
        Party party = parties.get(a.getId());
        return party != null && party == parties.get(b.getId());
    }

    /**
     * @return null if the player has no party
     */
    static Party get(Player player) {
        return parties.get(player.getId());
    }

    static void send(Player player, EndianWriter w) {
        if (w != null && player.getUser() != null) player.getUser().sendPacket(w);
    }

    private static void sendAll(Party party, EndianWriter w) {
        for (Party.Member m : party.members) send(m.player, w);
    }

    /**
     * Never call this while holding {@link #lock}
     */
    private static void pay(List<Payment> payments) {
        for (Payment p : payments) {
            // whoever is still in the game is going to be saved, which takes the same lock
            synchronized (PlayerGains.class) {
                if (!p.leaving && !p.player.isInGame()) continue;
                if (p.exp > 0 && p.hunting) PlayerGains.gainHuntingExp(p.player, p.exp);
                else if (p.exp > 0) PlayerGains.gainExp(p.player, p.exp);
                if (p.zed > 0) PlayerGains.gainZed(p.player, p.zed);
            }
        }
    }

    // region invitations

    /**
     * @return a result of {@link PartyPackets}
     */
    private static int check(Player inviter, Player target, boolean request) {
        if (inviter == target) return PartyPackets.Refusing;
        if (target == null || !inviter.isInGame() || !target.isInGame()) return PartyPackets.NotInMap;
        Map map = inviter.getMap();
        if (map == null || target.getMap() == null) return PartyPackets.NotInMap;
        // the board also shows players in other maps, but "You can't party with a character in another channel"
        if (request ? inviter.getUser().getChannel() != target.getUser().getChannel() : map != target.getMap()) {
            return PartyPackets.NotInMap;
        }

        Party party = get(inviter), other = get(target);
        if (other != null && (!request || party != null || other.getLeader() != target)) return PartyPackets.InParty;
        if (party != null && party.getLeader() != inviter) return PartyPackets.Refusing;
        if (party != null && party.isFull() || other != null && other.isFull()) return PartyPackets.Full;
        if (PartyRules.MaxLevelDifference > 0) {
            if (isTooDifferent(inviter, target)) return PartyPackets.LevelDifference;
            Party joined = other != null ? other : party;
            Player newMember = other != null ? inviter : target;
            if (joined != null && joined.members.stream().anyMatch(m -> isTooDifferent(m.player, newMember))) {
                return PartyPackets.LevelDifference;
            }
        }
        return PartyPackets.Joined;
    }

    private static boolean isTooDifferent(Player a, Player b) {
        return Math.abs(a.getLevel() - b.getLevel()) > PartyRules.MaxLevelDifference;
    }

    private static void sendResult(Invitation i, int result) {
        sendResult(i.inviter, i.request, result, i.target.getUsername());
    }

    private static void sendResult(Player inviter, boolean request, int result, String username) {
        // the options are only read from the result Joined, which join() sends
        send(inviter, request ? PartyPackets.getJoinResult(result, username)
                : PartyPackets.getInvitationResult(result, username, 0, 0));
    }

    /**
     * The client doesn't let the inviter do it again until it gets a result, so there always is one
     *
     * @param username for the message if there is no such player
     */
    static void invite(Player inviter, Player target, String username, boolean request, int lootMode, int payment) {
        synchronized (lock) {
            int result = check(inviter, target, request);
            if (result == PartyPackets.Joined && (refusesInvitations.test(target) || invitations.containsKey(target.getId())
                    || invitations.values().stream().anyMatch(i -> i.inviter == inviter))) {
                result = PartyPackets.Refusing;
            }
            if (result != PartyPackets.Joined) {
                sendResult(inviter, request, result, target == null ? username : target.getUsername());
                return;
            }
            Party party = get(inviter);
            Invitation i = party == null ? new Invitation(inviter, target, request, lootMode, payment)
                    : new Invitation(inviter, target, request, party.lootMode, party.payment);
            invitations.put(target.getId(), i);
            send(target, request ? PartyPackets.getJoinRequest(inviter.getUsername())
                    : PartyPackets.getInvitation(inviter, i.lootMode, i.payment));
        }
    }

    /**
     * Ignored if there is no such invitation (anymore)
     */
    static void answer(Player target, Player inviter, boolean request, boolean accepted) {
        synchronized (lock) {
            Invitation i = invitations.get(target.getId());
            if (i == null || i.target != target || i.inviter != inviter || i.request != request) return;
            invitations.remove(target.getId());

            // much can have changed since the invitation
            int result = accepted ? check(inviter, target, request) : PartyPackets.Refused;
            if (i.expires <= System.currentTimeMillis()) result = PartyPackets.Refused;
            if (result != PartyPackets.Joined) {
                sendResult(i, result);
                if (accepted && (result == PartyPackets.NotInMap || result == PartyPackets.Full)) {
                    send(target, PartyPackets.getInvitationResult(result, inviter.getUsername(), 0, 0));
                }
                return;
            }
            if (request && get(inviter) == null) join(target, inviter, Party.LootBasic, Party.PayExp);
            else join(inviter, target, i.lootMode, i.payment);
            if (request) sendResult(i, result);
        }
    }

    /**
     * @param lootMode options for a new party, if the leader doesn't have one
     */
    private static void join(Player leader, Player player, int lootMode, int payment) {
        Party party = get(leader);
        if (party == null) {
            party = new Party(leader, lootMode, payment);
            parties.put(leader.getId(), party);
        }
        party.members.add(new Party.Member(player));
        parties.put(player.getId(), party);

        sendAll(party, PartyPackets.getInvitationResult(PartyPackets.Joined, player.getUsername(), party.lootMode, party.payment));
        sendAll(party, PartyPackets.getMembers(party));
        sendAll(party, PartyPackets.getPoints(party.points));
        PartyBoard.onJoin(party, player);
    }
    // endregion

    // region leaving

    /**
     * @param quitting if the player is leaving the game and the calling thread saves them afterwards
     */
    static void leave(Player player, boolean quitting) {
        List<Payment> payments = new ArrayList<>();
        synchronized (lock) {
            remove(player, quitting, payments);
            if (quitting) {
                cancelInvitations(player);
                PartyBoard.remove(player);
                left.remove(player.getId());
            }
        }
        pay(payments);
    }

    private static void cancelInvitations(Player player) {
        for (Iterator<Invitation> it = invitations.values().iterator(); it.hasNext(); ) {
            Invitation i = it.next();
            if (i.inviter != player && i.target != player) continue;
            it.remove();
            sendResult(i, PartyPackets.NotInMap);
        }
    }

    private static void remove(Player player, boolean quitting, List<Payment> payments) {
        Party party = get(player);
        Party.Member member = party == null ? null : party.find(player);
        if (member == null) return;

        int totalLevel = party.getTotalLevel();
        boolean wasLeader = party.getLeader() == player;
        long share = PartyRules.getShare(party.points, player.getLevel(), totalLevel);
        party.points -= share;
        payments.add(new Payment(player, PartyRules.getLeaveExp(share), 0, quitting));

        party.members.remove(member);
        parties.remove(player.getId());
        left.add(player.getId());
        EndianWriter w = PartyPackets.getMemberLeft(party.getLeader().getId(), player.getId());
        send(player, w);
        sendAll(party, w);

        if (party.members.size() == 1) {
            // the last member's client has cleared its list as well
            Player last = party.getLeader();
            payments.add(new Payment(last, PartyRules.getLeaveExp(party.points), 0, false));
            parties.remove(last.getId());
            left.add(last.getId());
            party.members.clear();
            return;
        }
        // "the next player below the party leader in the party list is appointed", string 3121
        if (wasLeader) sendAll(party, PartyPackets.getLeaderResult(PartyPackets.LeaderChanged, party.getLeader().getId()));
        sendAll(party, PartyPackets.getPoints(party.points));
        if (wasLeader || party.nextLeader == player) party.nextLeader = null;
        if (party.vote != null) {
            if (party.vote.target == player) {
                party.vote = null;
            } else {
                party.vote.yes.remove(player);
                party.vote.no.remove(player);
                countVotes(party, false, payments);
            }
        }
    }
    // endregion

    // region leader and options

    static void offerLeader(Player leader, int playerID) {
        synchronized (lock) {
            Party party = get(leader);
            Player target = party == null ? null : party.find(playerID);
            if (target == null || target == leader || party.getLeader() != leader || party.nextLeader != null) {
                send(leader, PartyPackets.getLeaderResult(PartyPackets.LeaderError, 0));
                return;
            }
            party.nextLeader = target;
            party.nextLeaderExpires = System.currentTimeMillis() + PartyRules.AnswerMillis;
            send(target, PartyPackets.getLeaderOffer());
        }
    }

    static void answerLeaderOffer(Player player, boolean accepted) {
        synchronized (lock) {
            Party party = get(player);
            if (party == null || party.nextLeader != player) return;
            party.nextLeader = null;
            if (!accepted) {
                send(party.getLeader(), PartyPackets.getLeaderResult(PartyPackets.LeaderRefused, 0));
                return;
            }
            Party.Member member = party.find(player);
            party.members.remove(member);
            party.members.add(0, member);
            PartyBoard.onLeaderChanged(party);
            // finds the name in the old list
            sendAll(party, PartyPackets.getLeaderResult(PartyPackets.LeaderChanged, player.getId()));
            // some parts of the client take the first member for the leader [006384D0]
            sendAll(party, PartyPackets.getMembers(party));
        }
    }

    static void setOptions(Player leader, int lootMode, int payment) {
        synchronized (lock) {
            Party party = get(leader);
            // everyone who hears of a new member sends the options they know, so nothing is wrong if it isn't the leader
            if (party == null || party.getLeader() != leader) return;
            if (party.lootMode == lootMode && party.payment == payment) return;
            party.lootMode = lootMode;
            party.payment = payment;
            for (Party.Member m : party.members) {
                if (m.player != leader) send(m.player, PartyPackets.getOptions(lootMode, payment));
            }
        }
    }
    // endregion

    // region votes

    /**
     * @param kind   {@link PartyPackets#Expel}, {@link PartyPackets#PayZed} or {@link PartyPackets#PayExp}
     * @param target name of the member to expel
     */
    static void startVote(Player leader, int kind, String target) {
        List<Payment> payments = new ArrayList<>();
        synchronized (lock) {
            Party party = get(leader);
            Player expelled = party == null || kind != PartyPackets.Expel ? null : party.find(target);
            boolean allowed = party != null && party.getLeader() == leader && party.vote == null;
            if (kind == PartyPackets.Expel) {
                // the other one of two members can't be expelled, one menu of the client doesn't even offer it [00602F00]
                allowed = allowed && expelled != null && expelled != leader && party.members.size() > 2;
            } else {
                allowed = allowed && party.points > 0;
            }
            if (!allowed) {
                send(leader, PartyPackets.getVoteRejected(kind, target));
                return;
            }
            party.vote = new Party.Vote(kind, expelled);
            party.vote.yes.add(leader);
            EndianWriter w = PartyPackets.getVoteStart(kind, target);
            for (Party.Member m : party.members) {
                if (m.player != leader && m.player != expelled) send(m.player, w);
            }
            countVotes(party, false, payments);
        }
        pay(payments);
    }

    static void vote(Player player, int kind, String target, boolean yes) {
        List<Payment> payments = new ArrayList<>();
        synchronized (lock) {
            Party party = get(player);
            Party.Vote vote = party == null ? null : party.vote;
            if (vote == null || vote.target == player) return;
            if (kind == PartyPackets.AnyPayment ? vote.kind == PartyPackets.Expel : vote.kind != kind) return;
            if (kind == PartyPackets.Expel && !vote.target.getUsername().equals(target)) return;
            if (vote.yes.contains(player) || vote.no.contains(player)) return;
            (yes ? vote.yes : vote.no).add(player);
            countVotes(party, false, payments);
        }
        pay(payments);
    }

    /**
     * Ends the vote if nobody can change its result anymore
     *
     * @param expired if members who didn't answer are against it
     */
    private static void countVotes(Party party, boolean expired, List<Payment> payments) {
        Party.Vote vote = party.vote;
        int voters = party.members.size() - (vote.target == null ? 0 : 1);
        String username = vote.target == null ? "" : vote.target.getUsername();
        // voters may have left since it started
        boolean possible = vote.target == null || party.members.size() > 2;
        if (!possible || !PartyRules.isAccepted(vote.yes.size(), voters)) {
            if (possible && !expired && PartyRules.isAccepted(voters - vote.no.size(), voters)) return;
            party.vote = null;
            sendAll(party, PartyPackets.getVoteRejected(vote.kind, username));
            return;
        }
        party.vote = null;
        sendAll(party, PartyPackets.getVoteAccepted(vote.kind, username));
        if (vote.target != null) {
            remove(vote.target, false, payments);
            return;
        }
        int totalLevel = party.getTotalLevel();
        for (Party.Member m : party.members) {
            long share = PartyRules.getShare(party.points, m.player.getLevel(), totalLevel);
            if (vote.kind == PartyPackets.PayZed) payments.add(new Payment(m.player, 0, PartyRules.getZed(share), false));
            else payments.add(new Payment(m.player, share, 0, false));
        }
        party.points = 0;
    }
    // endregion

    static void chat(Player player, String text) {
        synchronized (lock) {
            Party party = get(player);
            if (party != null) sendAll(party, PartyPackets.getChat(text));
        }
    }

    // region hunting

    /**
     * Gives the experience of an npc to the killer and the members of their party in the same map
     */
    public static void reward(Player killer, long exp) {
        List<Payment> payments = new ArrayList<>();
        synchronized (lock) {
            Party party = get(killer);
            List<Player> nearby = getNearby(party, killer);
            if (nearby.size() > 1) {
                int totalLevel = nearby.stream().mapToInt(Player::getLevel).sum();
                addPoints(party, PartyRules.getPoints(exp, nearby.size()));
                long rest = exp;
                for (Player p : nearby) {
                    if (p == killer) continue;
                    long share = PartyRules.getShare(exp, p.getLevel(), totalLevel);
                    rest -= share;
                    payments.add(new Payment(p, share, 0, false, true));
                }
                exp = rest; // including what's lost by rounding
            }
        }
        PlayerGains.gainHuntingExp(killer, exp);
        pay(payments);
    }

    /**
     * @return the killer of an npc and everyone who shares the experience of it, see {@link #reward}
     */
    public static List<Player> getHunters(Player killer) {
        synchronized (lock) {
            List<Player> hunters = getNearby(get(killer), killer);
            if (hunters.isEmpty()) hunters.add(killer);
            return hunters;
        }
    }

    static void addPoints(Party party, long points) {
        points = Math.min(Integer.MAX_VALUE, party.points + points);
        if (points == party.points) return;
        party.points = (int) points;
        sendAll(party, PartyPackets.getPoints(party.points));
    }

    /**
     * @return living members in the player's map, in the order of the list
     */
    private static List<Player> getNearby(Party party, Player player) {
        List<Player> nearby = new ArrayList<>();
        Map map = player.getMap();
        if (party == null || map == null) return nearby;
        for (Party.Member m : party.members) {
            if (m.player == player || m.player.getMap() == map && m.player.getHp() > 0) nearby.add(m.player);
        }
        return nearby;
    }

    /**
     * @param ownerID who a drop belongs to, or 0
     * @return if the player may take the drop for their party, which then goes to {@link #getLooters}
     */
    // the client only tries to pick it up under the same condition [00457620]
    public static boolean isSharedLoot(Player player, int ownerID) {
        Party party = get(player);
        return party != null && ownerID != 0 && party.lootMode == Party.LootInOrder && parties.get(ownerID) == party;
    }

    /**
     * @return who should get the next drop, followed by the others in case there's no space
     */
    public static List<Player> getLooters(Player player) {
        synchronized (lock) {
            Party party = get(player);
            List<Player> nearby = getNearby(party, player);
            if (nearby.isEmpty()) {
                nearby.add(player); // just left
                return nearby;
            }
            int first = Math.floorMod(party.lootCount++, nearby.size());
            List<Player> looters = new ArrayList<>(nearby.subList(first, nearby.size()));
            looters.addAll(nearby.subList(0, first));
            return looters;
        }
    }

    public static void onLooted(Player player, short itemID, int quantity) {
        synchronized (lock) {
            for (Player p : getNearby(get(player), player)) send(p, PartyPackets.getLooted(player, itemID, quantity));
        }
    }
    // endregion

    /**
     * The client may have discarded packets while it was loading the map, so everything is sent again
     */
    static void onMapEnter(Player player) {
        synchronized (lock) {
            cancelInvitations(player);
            Party party = get(player);
            Party.Member member = party == null ? null : party.find(player);
            boolean wasLeft = left.remove(player.getId());
            if (member == null) {
                // clears the list even if it's empty
                if (wasLeft) send(player, PartyPackets.getMemberLeft(player.getId(), player.getId()));
                return;
            }
            if (player.getUser().getChannel() != party.channel) {
                // the client doesn't change channels while in a party [005257E0]. The caller may hold locks
                TaskExecutor.executeAsynchronously(() -> leave(player, false));
                return;
            }
            update(party);
            send(player, PartyPackets.getMemberLeft(player.getId(), player.getId()));
            send(player, PartyPackets.getMembers(party));
            send(player, PartyPackets.getOptions(party.lootMode, party.payment));
            send(player, PartyPackets.getPoints(party.points));
        }
    }

    /**
     * Tell the members what changed about each other. Health changes in too many places to announce each of them
     */
    private static void update(Party party) {
        boolean jobChanged = false;
        for (Party.Member m : party.members) {
            boolean level = m.level != m.player.getLevel(), map = m.mapID != m.player.getMapId();
            boolean health = m.isHealthChanged();
            jobChanged |= m.jobs != Party.Member.getJobs(m.player);
            m.refresh();
            if (level) sendAll(party, PartyPackets.getLevel(m));
            if (map) sendAll(party, PartyPackets.getMap(m));
            if (health && !level && !map) sendAll(party, PartyPackets.getHealth(m));
        }
        if (jobChanged) sendAll(party, PartyPackets.getMembers(party));
    }

    /**
     * Called periodically
     */
    static void update(long now) {
        List<Payment> payments = new ArrayList<>();
        synchronized (lock) {
            for (Iterator<Invitation> it = invitations.values().iterator(); it.hasNext(); ) {
                Invitation i = it.next();
                if (i.expires > now) continue;
                it.remove();
                sendResult(i, PartyPackets.Refused);
            }
            for (Party party : new HashSet<>(parties.values())) {
                update(party);
                if (party.nextLeader != null && party.nextLeaderExpires <= now) {
                    party.nextLeader = null;
                    send(party.getLeader(), PartyPackets.getLeaderResult(PartyPackets.LeaderRefused, 0));
                }
                if (party.vote != null && party.vote.expires <= now) countVotes(party, true, payments);
            }
        }
        pay(payments);
    }
}
