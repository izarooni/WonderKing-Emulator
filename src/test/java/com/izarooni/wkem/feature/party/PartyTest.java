package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.combat.Combat;
import com.izarooni.wkem.feature.combat.MapDrops;
import com.izarooni.wkem.feature.portals.PortalsFeature;
import com.izarooni.wkem.feature.skills.SkillEffects;
import com.izarooni.wkem.feature.skills.SkillFactory;
import com.izarooni.wkem.feature.skills.SkillPacketCreator;
import com.izarooni.wkem.feature.skills.TemplateSkill;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.MapFactory;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.Trunk;
import com.izarooni.wkem.util.ScriptRunner;
import org.apache.mina.core.future.WriteFuture;
import org.h2.jdbcx.JdbcConnectionPool;

import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Run from the directory that contains the 'value' folder. No database is used.
 */
public class PartyTest {

    /**
     * Applies party packets the way the client does
     */
    private static class FakeUser extends User {
        final List<byte[]> sent = new ArrayList<>();
        // the client's globals: 5 entries [007CC40D4], leader [007CC41AC], count [007CC41B4], points [007CC41E8]
        final byte[][] entries = new byte[5][39];
        int leader, count, points;
        boolean waiting; // for the answer to an invitation [00A8EA4C]

        FakeUser() {
            super(null);
        }

        @Override
        public synchronized WriteFuture sendPacket(EndianWriter packet) {
            byte[] b = packet.array();
            sent.add(b);
            apply(u16(b, 0), Arrays.copyOfRange(b, 2, b.length));
            return null;
        }

        private int find(int id) {
            for (int i = 0; i < count; i++) {
                if (u16(entries[i], 0) == id) return i;
            }
            return -1;
        }

        private void apply(int opcode, byte[] b) {
            switch (opcode) {
                case 127:
                    size(24, b);
                    waiting = false;
                    break;
                case 128: // [004C56D0]
                    size(5 + b[4] * 39, b);
                    check(b[4] >= 2 && b[4] <= 5, "2 to 5 members");
                    leader = u16(b, 0);
                    count = b[4];
                    for (int i = 0; i < count; i++) {
                        entries[i] = Arrays.copyOfRange(b, 5 + i * 39, 44 + i * 39);
                        check(u16(entries[i], 3) > 0, "level of an entry");
                        check(u16(entries[i], 32) > 0 && u16(entries[i], 36) > 0, "maximums of an entry");
                    }
                    break;
                case 129: // [004C5780]
                    size(5, b);
                    if (u16(b, 3) == getPlayer().getId() || count == 2) {
                        for (byte[] e : entries) Arrays.fill(e, (byte) 0);
                        count = points = 0;
                    } else {
                        int index = find(u16(b, 3));
                        check(index >= 0, "the client would remove the first member");
                        for (int i = index; i < 4; i++) entries[i] = entries[i + 1];
                        entries[4] = new byte[39];
                        count--;
                        if (find(u16(b, 0)) >= 0) leader = u16(b, 0);
                    }
                    break;
                case 130: // [004C5D10]
                case 131: // [004C5D90]
                    size(12, b);
                    check(find(u16(b, 0)) >= 0, "update of a member");
                    System.arraycopy(b, 2, entries[find(u16(b, 0))], opcode == 130 ? 3 : 5, 2);
                    System.arraycopy(b, 4, entries[find(u16(b, 0))], 30, 8);
                    break;
                case 175: // [004C7A90]
                    size(10, b);
                    check(find(u16(b, 0)) >= 0, "update of a member");
                    System.arraycopy(b, 2, entries[find(u16(b, 0))], 30, 8);
                    break;
                case 140:
                    size(4, b);
                    points = new EndianReader(b).readInt();
                    break;
                case 152:
                    size(22, b);
                    if (b[0] == 1 && b[1] != 0) points = 0;
                    break;
                case 174:
                    check(b.length - 1 == (b[0] & 0xFF) && b.length <= 128, "chat fits the client's buffer");
                    break;
                case 239:
                    size(0, b);
                    break;
                case 240: // [004CB200]
                    size(3, b);
                    if (b[0] == 0) {
                        check(find(u16(b, 1)) >= 0, "new leader is a member");
                        leader = u16(b, 1);
                    }
                    break;
            }
        }

        private void size(int expected, byte[] b) {
            equal(expected, b.length, "body size of " + u16(sent.get(sent.size() - 1), 0));
        }

        synchronized List<byte[]> of(int opcode) {
            return sent.stream().filter(b -> u16(b, 0) == opcode).map(b -> Arrays.copyOfRange(b, 2, b.length))
                    .collect(Collectors.toList());
        }

        byte[] only(int opcode) {
            List<byte[]> all = of(opcode);
            equal(1, all.size(), "number of packets " + opcode);
            return all.get(0);
        }

        synchronized void clear() {
            sent.clear();
        }

        synchronized List<Integer> ids() {
            List<Integer> ids = new ArrayList<>();
            for (int i = 0; i < count; i++) ids.add(u16(entries[i], 0));
            return ids;
        }
    }

    private static AssertionError failure;
    private static int checks, nextID = 1;
    private static Channel channel, otherChannel;

    private static synchronized void check(boolean ok, String what) {
        checks++;
        if (ok) return;
        AssertionError e = new AssertionError(what);
        if (failure == null) failure = e; // it may be on a thread of the server
        throw e;
    }

    private static void equal(Object expected, Object actual, String what) {
        check(expected.equals(actual), what + ": expected " + expected + " but got " + actual);
    }

    private static int u16(byte[] b, int i) {
        return b[i] & 0xFF | (b[i + 1] & 0xFF) << 8;
    }

    private static String text(byte[] b, int offset, int size) {
        String s = new String(b, offset, size);
        return s.indexOf('\0') < 0 ? s : s.substring(0, s.indexOf('\0'));
    }

    private static FakeUser enter(Map map, int level) {
        FakeUser user = new FakeUser();
        user.setChannel(channel);
        Player player = new Player();
        player.setId(nextID++);
        player.setUsername("p" + player.getId());
        player.setJob((byte) 2);
        player.setLevel((short) level);
        player.setDex((short) 6);
        player.setVitality((short) 16);
        player.setWisdom((short) 11);
        player.setUser(user);
        user.setPlayer(player);
        player.recalculate();
        player.setHp(player.getMaxHp());
        channel.getPlayers().put(player.getId(), player);
        map.addEntity(player);
        Features.onGameEnter(player);
        user.clear();
        return user;
    }

    private static void quit(FakeUser... users) {
        for (FakeUser u : users) {
            Features.onGameLeave(u.getPlayer());
            u.getPlayer().dispose();
            u.getChannel().getPlayers().remove(u.getPlayer().getId(), u.getPlayer());
        }
    }

    private static void send(User user, int opcode, byte... body) throws Exception {
        PacketRequest request = PacketOperations.handlerOf(opcode).getDeclaredConstructor().newInstance();
        request.setUser(user);
        if (request.process(new EndianReader(body))) request.run();
    }

    private static EndianWriter body(int... bytes) {
        EndianWriter w = new EndianWriter();
        for (int b : bytes) w.write(b);
        return w;
    }

    private static byte[] named(EndianWriter w, String name, int... rest) {
        w.writeAsciiString(name, 20);
        for (int b : rest) w.write(b);
        return w.array();
    }

    // the requests as the client builds them

    private static void invite(FakeUser a, FakeUser b, int loot, int payment) throws Exception {
        a.waiting = true;
        int id = b.getPlayer().getId();
        byte[] body = named(body(0, id, id >> 8), b.getPlayer().getUsername(), loot, payment);
        equal(25, body.length, "size of an invitation");
        send(a, 126, body);
    }

    private static void accept(FakeUser b, FakeUser a) throws Exception {
        int id = a.getPlayer().getId();
        byte[] body = named(body(1, 0, id, id >> 8), a.getPlayer().getUsername(), 0, 0);
        equal(26, body.length, "size of an answer");
        send(b, 127, body);
    }

    private static void leave(FakeUser a) throws Exception {
        send(a, 134, (byte) a.getPlayer().getId(), (byte) (a.getPlayer().getId() >> 8));
    }

    private static void expel(FakeUser leader, FakeUser target) throws Exception {
        send(leader, 152, named(body(0, 0), target.getPlayer().getUsername()));
    }

    private static void voteExpel(FakeUser user, FakeUser target, boolean yes) throws Exception {
        send(user, 152, named(body(1, 0, yes ? 0 : 1), target.getPlayer().getUsername()));
    }

    private static FakeUser[] party(Map map, int... levels) throws Exception {
        FakeUser[] users = new FakeUser[levels.length];
        for (int i = 0; i < levels.length; i++) {
            users[i] = enter(map, levels[i]);
            if (i == 0) continue;
            invite(users[0], users[i], 0, 0);
            accept(users[i], users[0]);
        }
        for (FakeUser u : users) consistent(u);
        for (FakeUser u : users) u.clear();
        return users;
    }

    /** the client shows what the server knows */
    private static void consistent(FakeUser u) {
        synchronized (Parties.lock) {
            Party party = Parties.get(u.getPlayer());
            if (party == null) {
                equal(0, u.count, "members shown to someone without a party");
                return;
            }
            equal(party.members.stream().map(m -> m.player.getId()).collect(Collectors.toList()), u.ids(), "members");
            equal(party.getLeader().getId(), u.leader, "leader");
            equal(party.points, u.points, "points");
            for (int i = 0; i < u.count; i++) {
                Party.Member m = party.members.get(i);
                equal(m.level, u16(u.entries[i], 3), "level");
                equal(m.mapID, u16(u.entries[i], 5), "map");
                equal(m.hp, u16(u.entries[i], 30), "hp");
            }
        }
    }

    private static void tick() {
        Parties.update(System.currentTimeMillis());
    }

    private static void timeout() {
        Parties.update(System.currentTimeMillis() + PartyRules.AnswerMillis + 1000);
    }

    public static void main(String[] args) {
        int status = 1;
        try {
            // positions are saved in the background
            Field pool = Trunk.class.getDeclaredField("pool");
            pool.setAccessible(true);
            pool.set(null, JdbcConnectionPool.create("jdbc:h2:mem:party;DB_CLOSE_DELAY=-1", "root", ""));
            try (Connection con = Trunk.getConnection()) {
                Trunk.migrate(con);
                for (String script : new PortalsFeature().migrations()) {
                    try (InputStreamReader r = new InputStreamReader(PartyTest.class.getClassLoader().getResourceAsStream(script))) {
                        ScriptRunner.eval(con, r);
                    }
                }
                con.createStatement().execute("alter table player_positions drop constraint fk_player_positions_players");
            }
            DataReader.createCache();
            Features.init();
            channel = new Channel(0, 0, "127.0.0.1", 0, 10); // any free port
            otherChannel = new Channel(0, 1, "127.0.0.1", 0, 10);

            joining();
            refusedInvitations();
            leaving();
            leader();
            options();
            votes();
            quitOpcode();
            updates();
            chat();
            hunting();
            questKills();
            loot();
            skills();
            malformed();
            board();
            commands();
            races();
            if (failure != null) throw failure;
            System.out.println("passed, " + checks + " checks");
            status = 0;
        } catch (Throwable t) {
            t.printStackTrace();
        }
        System.exit(status);
    }

    private static void joining() throws Exception {
        Map map = new Map(301);
        FakeUser a = enter(map, 10), b = enter(map, 20), c = enter(map, 30);
        a.getPlayer().setJob2((byte) 7);
        invite(a, b, 1, 1);
        byte[] r = b.only(126);
        equal(25, r.length, "size");
        equal(0, (int) r[0], "type");
        equal(a.getPlayer().getId(), u16(r, 1), "inviter");
        equal(a.getPlayer().getUsername(), text(r, 3, 20), "inviter's name");
        equal(1, (int) r[23], "loot mode");
        equal(1, (int) r[24], "payment");
        check(a.waiting, "no result yet");
        check(Parties.get(a.getPlayer()) == null, "no party of one");

        accept(b, a);
        for (FakeUser u : new FakeUser[]{a, b}) {
            r = u.only(127);
            equal(0, (int) r[1], "joined");
            equal(b.getPlayer().getUsername(), text(r, 2, 20), "who joined");
            equal(1, (int) r[22], "loot mode");
            equal(1, (int) r[23], "payment");
            r = u.only(128);
            equal(83, r.length, "size for two members");
            equal(a.getPlayer().getUsername(), text(r, 5 + 7, 20), "leader's name");
            equal(2, (int) r[5 + 2], "job");
            equal(7, (int) r[5 + 27], "second job");
            equal(301, u16(r, 5 + 5), "map");
            equal(20, u16(r, 5 + 39 + 3), "level");
            equal(b.getPlayer().getHp(), u16(r, 5 + 39 + 30), "hp");
            equal(b.getPlayer().getMaxMp(), u16(r, 5 + 39 + 36), "maximum mp");
            consistent(u);
        }
        check(!a.waiting, "result received");
        // every client sends the options after someone joined, with the payment the other way round
        send(a, 377, (byte) 1, (byte) 0);
        send(b, 377, (byte) 1, (byte) 0);
        equal(0, a.of(377).size() + b.of(377).size(), "nothing changed");

        // later options of an invitation don't change those of the party
        invite(a, c, 0, 0);
        accept(c, a);
        equal(1, Parties.get(c.getPlayer()).lootMode, "loot mode is kept");
        equal(1, (int) c.only(126)[23], "loot mode shown is that of the party");
        for (FakeUser u : new FakeUser[]{a, b, c}) consistent(u);
        check(Parties.isSameParty(b.getPlayer(), c.getPlayer()), "same party");
        quit(a, b, c);
        check(!Parties.isSameParty(b.getPlayer(), c.getPlayer()), "party is gone");
    }

    private static void result(FakeUser a, int code, String what) {
        equal(code, (int) a.only(127)[1], what);
        check(!a.waiting, "waiting ended: " + what);
        a.clear();
    }

    private static void refusedInvitations() throws Exception {
        Map map = new Map(301), other = new Map(302);
        FakeUser a = enter(map, 10), b = enter(map, 10), c = enter(map, 10), far = enter(other, 10);
        invite(a, a, 0, 0);
        result(a, PartyPackets.Refusing, "invited themselves");
        invite(a, far, 0, 0);
        result(a, PartyPackets.NotInMap, "other map");
        FakeUser gone = enter(map, 10);
        quit(gone);
        invite(a, gone, 0, 0);
        result(a, PartyPackets.NotInMap, "offline");

        // never sent
        accept(b, a);
        check(Parties.get(a.getPlayer()) == null, "no invitation");

        // both sides are busy
        invite(a, b, 0, 0);
        a.clear();
        invite(c, b, 0, 0);
        result(c, PartyPackets.Refusing, "target is already invited");
        accept(c, a);
        check(Parties.get(a.getPlayer()) == null, "someone else's invitation");

        // no answer
        timeout();
        result(a, PartyPackets.Refused, "timeout");
        accept(b, a);
        check(Parties.get(a.getPlayer()) == null, "too late");

        // the inviter leaves the map
        invite(a, b, 0, 0);
        a.clear();
        other.addEntity(a.getPlayer());
        result(a, PartyPackets.NotInMap, "inviter changed the map");
        accept(b, a);
        check(Parties.get(b.getPlayer()) == null, "inviter is elsewhere");
        map.addEntity(a.getPlayer());

        // either one quits
        invite(a, b, 0, 0);
        a.clear();
        quit(b);
        result(a, PartyPackets.NotInMap, "target quit");
        invite(a, c, 0, 0);
        quit(a);
        accept(c, a);
        check(Parties.get(c.getPlayer()) == null, "inviter quit");

        FakeUser[] p = party(map, 1, 2, 3, 4);
        invite(p[1], c, 0, 0);
        result(p[1], PartyPackets.Refusing, "not the leader");
        FakeUser[] q = party(map, 1, 1);
        invite(p[0], q[1], 0, 0);
        result(p[0], PartyPackets.InParty, "in another party");
        invite(p[0], p[1], 0, 0);
        result(p[0], PartyPackets.InParty, "in the same party");
        invite(p[0], c, 0, 0);
        accept(c, p[0]);
        accept(c, p[0]); // twice
        equal(5, Parties.get(c.getPlayer()).members.size(), "full");
        p[0].clear();
        FakeUser d = enter(map, 1);
        invite(p[0], d, 0, 0);
        result(p[0], PartyPackets.Full, "party is full");
        quit(p);
        quit(q);
        quit(c, d, far);
    }

    private static void leaving() throws Exception {
        Map map = new Map(301);
        FakeUser[] p = party(map, 10, 10, 10, 10);
        // an id of another member doesn't make them leave
        send(p[2], 134, (byte) p[1].getPlayer().getId(), (byte) (p[1].getPlayer().getId() >> 8));
        check(Parties.get(p[2].getPlayer()) == null, "the sender leaves");
        equal(3, Parties.get(p[1].getPlayer()).members.size(), "one less");
        for (FakeUser u : p) consistent(u);

        leave(p[0]);
        equal(p[1].getPlayer().getId(), p[3].leader, "the next in the list leads");
        equal(0, (int) p[3].only(240)[0], "clients are told about it");
        for (FakeUser u : p) consistent(u);

        quit(p[3]); // disconnect
        check(Parties.get(p[1].getPlayer()) == null, "disbanded");
        for (int i = 0; i < 3; i++) consistent(p[i]);
        p[1].clear();
        leave(p[1]);
        equal(p[1].getPlayer().getId(), u16(p[1].only(129), 3), "a client that believes to have a party is corrected");
        // and can start over
        invite(p[1], p[0], 0, 0);
        accept(p[0], p[1]);
        consistent(p[0]);

        // points are paid with a loss
        long before = p[0].getPlayer().getExp();
        synchronized (Parties.lock) {
            Parties.addPoints(Parties.get(p[0].getPlayer()), 100);
        }
        equal(100, p[0].points, "points");
        leave(p[0]);
        equal(before + 40, p[0].getPlayer().getExp(), "80% of half the points");
        equal(0, p[1].points, "no points without a party");
        quit(p[0], p[1], p[2]);
    }

    private static void leader() throws Exception {
        Map map = new Map(301);
        FakeUser[] p = party(map, 10, 10, 10);
        int id = p[2].getPlayer().getId();
        send(p[1], 239, (byte) id, (byte) (id >> 8));
        equal(2, (int) p[1].only(240)[0], "only the leader can");
        send(p[0], 239, (byte) 0xFF, (byte) 0x0F);
        equal(2, (int) p[0].only(240)[0], "not a member");
        send(p[1], 240, (byte) 0);
        equal(p[0].getPlayer(), Parties.get(p[0].getPlayer()).getLeader(), "nobody asked");

        p[0].clear();
        send(p[0], 239, (byte) id, (byte) (id >> 8));
        p[2].only(239);
        send(p[2], 240, (byte) 1);
        equal(1, (int) p[0].only(240)[0], "refused");
        send(p[2], 240, (byte) 0);
        equal(p[0].getPlayer(), Parties.get(p[0].getPlayer()).getLeader(), "already refused");

        p[0].clear();
        send(p[0], 239, (byte) id, (byte) (id >> 8));
        timeout();
        equal(1, (int) p[0].only(240)[0], "no answer");

        send(p[0], 239, (byte) id, (byte) (id >> 8));
        send(p[2], 240, (byte) 0);
        for (FakeUser u : p) {
            consistent(u);
            equal(id, u.leader, "new leader");
            equal(id, u.ids().get(0), "the leader is the first member");
        }
        quit(p);
    }

    private static void options() throws Exception {
        Map map = new Map(301);
        FakeUser[] p = party(map, 10, 10);
        send(p[1], 377, (byte) 1, (byte) 1);
        equal(0, Parties.get(p[0].getPlayer()).lootMode, "only the leader");
        send(p[0], 377, (byte) 5, (byte) 1);
        equal(0, Parties.get(p[0].getPlayer()).lootMode, "invalid");
        send(p[0], 377, (byte) 1, (byte) 0);
        check(Arrays.equals(new byte[]{1, 0}, p[1].only(377)), "same encoding in both directions");
        equal(Party.PayZed, Parties.get(p[0].getPlayer()).payment, "0 is zed");
        quit(p);
    }

    private static void votes() throws Exception {
        Map map = new Map(301);
        FakeUser[] p = party(map, 10, 10, 10, 10);
        expel(p[1], p[2]);
        equal(2, (int) p[1].only(152)[0], "only the leader");
        expel(p[0], p[0]);
        equal(2, (int) p[0].only(152)[0], "not the leader");
        for (FakeUser u : p) u.clear();

        expel(p[0], p[3]);
        byte[] r = p[1].only(152);
        equal(0, (int) r[0], "vote");
        equal(0, (int) r[1], "expel");
        equal(p[3].getPlayer().getUsername(), text(r, 2, 20), "who");
        equal(0, p[3].of(152).size(), "the target isn't asked");
        voteExpel(p[3], p[3], false);
        voteExpel(p[0], p[3], true); // twice
        check(Parties.get(p[3].getPlayer()) != null, "one of three votes");
        voteExpel(p[1], p[3], true);
        check(Parties.get(p[3].getPlayer()) == null, "two of three votes");
        equal(1, (int) p[3].of(152).get(0)[0], "expelled");
        for (FakeUser u : p) consistent(u);

        for (FakeUser u : p) u.clear();
        expel(p[0], p[2]);
        voteExpel(p[1], p[2], false);
        equal(2, (int) p[0].only(152)[0], "one of two votes isn't enough");
        check(Parties.get(p[2].getPlayer()) != null, "still a member");

        p[0].clear();
        expel(p[0], p[2]);
        timeout();
        equal(2, (int) p[0].only(152)[0], "nobody answered");

        // payment
        p[0].clear();
        send(p[0], 152, (byte) 0, (byte) 2);
        equal(2, (int) p[0].only(152)[0], "nothing to pay");
        synchronized (Parties.lock) {
            Parties.addPoints(Parties.get(p[0].getPlayer()), 90);
        }
        for (FakeUser u : p) u.clear();
        send(p[0], 152, (byte) 0, (byte) 1);
        equal(1, (int) p[1].only(152)[1], "zed");
        send(p[1], 152, (byte) 1, (byte) 0, (byte) 1); // refusing doesn't say what for
        send(p[2], 152, (byte) 1, (byte) 0, (byte) 1);
        equal(2, (int) p[0].only(152)[0], "refused");
        equal(90, p[0].points, "points are kept");

        long[] zed = new long[3], exp = new long[3];
        for (int i = 0; i < 3; i++) zed[i] = p[i].getPlayer().getZed();
        send(p[0], 152, (byte) 0, (byte) 1);
        send(p[1], 152, (byte) 1, (byte) 1, (byte) 0);
        for (int i = 0; i < 3; i++) equal(zed[i] + 90, (long) p[i].getPlayer().getZed(), "30 points as zed");
        for (int i = 0; i < 3; i++) consistent(p[i]);

        synchronized (Parties.lock) {
            Parties.addPoints(Parties.get(p[0].getPlayer()), 90);
        }
        for (int i = 0; i < 3; i++) exp[i] = p[i].getPlayer().getExp();
        send(p[0], 152, (byte) 0, (byte) 2);
        send(p[2], 152, (byte) 1, (byte) 1, (byte) 0); // zed isn't the question
        equal(90, p[0].points, "wrong vote");
        send(p[2], 152, (byte) 1, (byte) 2, (byte) 0);
        for (int i = 0; i < 3; i++) equal(exp[i] + 30, p[i].getPlayer().getExp(), "30 points as experience");

        // the vote ends when too few are left
        expel(p[0], p[2]);
        p[0].clear();
        quit(p[1]);
        equal(2, (int) p[0].only(152)[0], "nobody can be expelled from a party of two");
        check(Parties.get(p[2].getPlayer()) != null, "still a member");
        expel(p[0], p[2]);
        check(Parties.get(p[2].getPlayer()) != null, "still a member");
        quit(p[0], p[2], p[3]);
    }

    private static void quitOpcode() throws Exception {
        Map map = new Map(301);
        FakeUser[] p = party(map, 10, 10, 10);
        voteExpel(p[1], p[2], true);
        send(p[1], 152, (byte) 0, (byte) 2);
        check(channel.getPlayer(p[1].getPlayer().getId()) == p[1].getPlayer(), "voting doesn't leave the game");
        send(p[1], 152);
        check(channel.getPlayer(p[1].getPlayer().getId()) == null, "quit");
        check(p[1].getPlayer().getMap() == null, "left the map");
        check(Parties.get(p[1].getPlayer()) == null, "left the party");
        consistent(p[0]);
        consistent(p[2]);
        quit(p[0], p[2]);
    }

    private static void updates() throws Exception {
        Map map = new Map(301), other = new Map(302);
        FakeUser[] p = party(map, 10, 10, 10);
        Player b = p[1].getPlayer();
        synchronized (Parties.lock) { // keeps the periodic update away
            tick();
            p[0].clear();
            b.setHp(1);
            tick();
            byte[] r = p[0].only(175);
            equal(b.getId(), u16(r, 0), "who");
            equal(1, u16(r, 2), "hp");
            equal(b.getMaxHp(), u16(r, 4), "maximum hp");
            tick();
            equal(1, p[0].of(175).size(), "nothing changed");
            b.setLevel((short) 300);
            tick();
            equal(300, u16(p[0].only(130), 2), "level");
            b.setJob2((byte) 9);
            tick();
            equal(9, (int) p[0].only(128)[5 + 39 + 27], "job");
        }
        for (FakeUser u : p) u.clear();
        other.addEntity(b);
        equal(302, u16(p[0].only(131), 2), "map");
        // everything is sent again to the one who moved
        equal(b.getId(), u16(p[1].only(129), 3), "reset");
        p[1].only(128);
        for (FakeUser u : p) consistent(u);

        // someone who left while loading a map, so the client may not have noticed
        leave(p[1]);
        p[1].clear();
        map.addEntity(b);
        equal(b.getId(), u16(p[1].only(129), 3), "reset without a party");
        other.addEntity(b);
        equal(1, p[1].of(129).size(), "only once");

        // the client doesn't allow this in a party
        otherChannel.getPlayers().put(p[2].getPlayer().getId(), p[2].getPlayer());
        channel.getPlayers().remove(p[2].getPlayer().getId());
        p[2].setChannel(otherChannel);
        other.addEntity(p[2].getPlayer());
        for (int i = 0; i < 100 && Parties.get(p[2].getPlayer()) != null; i++) Thread.sleep(20);
        check(Parties.get(p[2].getPlayer()) == null, "a party stays on one channel");
        quit(p);
    }

    private static void chat() throws Exception {
        Map map = new Map(301);
        FakeUser[] p = party(map, 10, 10);
        FakeUser c = enter(map, 10);
        String name = p[0].getPlayer().getUsername();
        String text = name + " : hi";
        EndianWriter w = body(text.length() + 1);
        w.writeAsciiString(text);
        w.write(0);
        send(p[0], 174, w.array());
        for (FakeUser u : p) equal(text, text(u.only(174), 1, text.length()), "message");
        equal(0, c.of(174).size(), "not in the party");
        send(c, 174, w.array());
        equal(1, p[0].of(174).size(), "nothing from outside");

        p[1].clear();
        w = body(255);
        w.writeAsciiString(new String(new char[255]).replace('\0', 'x'));
        send(p[0], 174, w.array());
        byte[] r = p[1].only(174);
        check(text(r, 1, r.length - 1).startsWith(name + " : xxx"), "name can't be faked");
        quit(p);
        quit(c);
    }

    private static void hunting() throws Exception {
        Map map = new Map(301), other = new Map(302);
        // levels high enough that the experience is not lost in level ups
        FakeUser[] p = party(map, 50, 100, 50);
        FakeUser far = p[2];
        other.addEntity(far.getPlayer());
        long[] exp = {p[0].getPlayer().getExp(), p[1].getPlayer().getExp(), far.getPlayer().getExp()};
        Parties.reward(p[0].getPlayer(), 1000);
        equal(exp[0] + 334, p[0].getPlayer().getExp(), "a third and the rest");
        equal(exp[1] + 666, p[1].getPlayer().getExp(), "two thirds");
        equal(exp[2], far.getPlayer().getExp(), "not in the map");
        equal(100, p[0].points, "points");
        for (FakeUser u : p) consistent(u);

        p[1].getPlayer().setHp(0);
        Parties.reward(p[0].getPlayer(), 1000);
        equal(exp[0] + 1334, p[0].getPlayer().getExp(), "the other one is dead");
        equal(100, p[0].points, "no points alone");
        p[1].getPlayer().setHp(1);

        exp = new long[]{p[0].getPlayer().getExp(), p[1].getPlayer().getExp()};
        p[1].getPlayer().getStorage().put(com.izarooni.wkem.life.meta.storage.StorageType.Cash, new com.izarooni.wkem.feature.cashshop.CashStorage(
                com.izarooni.wkem.life.meta.storage.StorageType.Cash, java.util.List.of(new com.izarooni.wkem.feature.cashshop.CashItem((short) 4256, 1, (byte) 0, 0))));
        Parties.reward(p[0].getPlayer(), 1000);
        equal(exp[0] + 334, p[0].getPlayer().getExp(), "no ticket");
        equal(exp[1] + 666 + 333, p[1].getPlayer().getExp(), "150% ticket of the other member");

        quit(p);

        FakeUser alone = enter(map, 50);
        Parties.reward(alone.getPlayer(), 10);
        equal(10L, alone.getPlayer().getExp(), "without a party");
        quit(alone);

        // a real kill
        for (int id = 1; id < 300; id++) {
            if (MapFactory.get(id) == null) continue;
            Map field = new Map(id);
            for (Npc npc : field.getNpcs().values()) {
                long gained = NpcFactory.getNpc(npc.getTemplate().id).exp;
                if (gained < 10) continue;
                p = party(field, 100, 100);
                if (Combat.damageNpc(p[0].getPlayer(), field, npc, npc.getHp())) {
                    equal(gained, p[0].getPlayer().getExp() + p[1].getPlayer().getExp(), "experience of npc " + npc.getTemplate().id);
                    equal(gained / 2, p[1].getPlayer().getExp(), "half of it");
                    equal((int) (gained / 10), p[1].points, "points");
                    quit(p);
                    return;
                }
                quit(p);
            }
        }
        check(false, "no npc to kill");
    }

    private static String quest(FakeUser u, String command) throws Exception {
        return Commands.getCommands().get("quest").handler.run(u.getPlayer(), command.split(" "));
    }

    private static void kill(FakeUser killer, Map map, int npcID) {
        Npc npc = map.getNpcs().values().stream().filter(n -> n.getTemplate().id == npcID && !n.isDead()).findFirst().get();
        check(Combat.damageNpc(killer.getPlayer(), map, npc, npc.getHp()), "killed npc " + npcID);
    }

    private static void questKills() throws Exception {
        // quest 44: the mission in map 11 is to kill npc 185
        Map mission = new Map(11), other = new Map(302);
        FakeUser[] p = party(mission, 50, 50, 50, 50);
        FakeUser stranger = enter(mission, 50);
        other.addEntity(p[2].getPlayer());
        p[3].getPlayer().setHp(0);
        for (FakeUser u : new FakeUser[]{p[0], p[1], p[2], p[3], stranger}) {
            check(quest(u, "accept 44").startsWith("Accepted"), "quest 44 accepted");
            check(!quest(u, "list").contains("done"), "mission not cleared yet");
        }
        kill(p[0], mission, 185);
        check(quest(p[0], "list").contains("done"), "mission of the killer");
        check(quest(p[1], "list").contains("done"), "mission of a member in the map");
        check(!quest(p[2], "list").contains("done"), "mission of a member in another map");
        check(!quest(p[3], "list").contains("done"), "mission of a dead member");
        check(!quest(stranger, "list").contains("done"), "mission of someone else");
        quit(p);
        quit(stranger);

        // quest 2: kill npc 20 three times, in any map
        Map field = null;
        for (int id = 1; id < 400 && field == null; id++) {
            if (MapFactory.get(id) == null) continue;
            Map map = new Map(id);
            if (map.getNpcs().values().stream().filter(n -> n.getTemplate().id == 20).count() > 1) field = map;
        }
        p = party(field, 50, 50);
        for (FakeUser u : p) quest(u, "accept 2");
        kill(p[0], field, 20);
        for (FakeUser u : p) check(quest(u, "list").contains("npc 20 1/3"), "one kill for both");
        leave(p[1]);
        kill(p[1], field, 20);
        check(quest(p[0], "list").contains("npc 20 1/3"), "not in the party anymore");
        check(quest(p[1], "list").contains("npc 20 2/3"), "alone");
        quit(p);
    }

    private static void loot() throws Exception {
        Map map = new Map(301);
        FakeUser[] p = party(map, 10, 10);
        FakeUser c = enter(map, 10);
        Player a = p[0].getPlayer(), b = p[1].getPlayer();
        MapDrops drops = map.getDrops();
        MapDrops.Drop d = drops.spawn(a.getId(), 10, MapDrops.MoneyItem, 5, 113, 0);
        check(!drops.pickup(b, d.index), "basic: only the owner");
        check(drops.pickup(a, d.index), "basic: the owner");
        equal(5, a.getZed(), "money");

        send(p[0], 377, (byte) 1, (byte) 1);
        for (int i = 0; i < 4; i++) {
            d = drops.spawn(a.getId(), 10, MapDrops.MoneyItem, 5, 113, 0);
            check(!drops.pickup(c.getPlayer(), d.index), "not a member");
            p[0].clear();
            check(drops.pickup(b, d.index), "in order: any member");
            byte[] r = p[0].of(49).stream().filter(x -> x[1] == 2).findFirst().get();
            equal(10, r.length, "size of the message");
            equal(i % 2 == 0 ? a.getId() : b.getId(), u16(r, 2), "who got it");
            equal((int) MapDrops.MoneyItem, u16(r, 4), "money");
        }
        equal(15, a.getZed(), "every other drop");
        equal(10, b.getZed(), "every other drop");

        // no space
        for (int i = 0; i < 25; i++) drops.pickup(a, drops.spawn(0, 0, (short) 150, 1, 113, 0).index);
        long had = a.getStorage().get(StorageType.Equip).findItem(i -> true).count();
        long hadB = b.getStorage().get(StorageType.Equip).findItem(i -> true).count();
        for (int i = 0; i < 2; i++) {
            check(drops.pickup(a, drops.spawn(a.getId(), 10, new Item((short) 150), 113, 0).index), "someone has space");
        }
        equal(had, a.getStorage().get(StorageType.Equip).findItem(i -> true).count(), "the full bag");
        equal(hadB + 2, b.getStorage().get(StorageType.Equip).findItem(i -> true).count(), "the other one gets both");
        quit(p);
        quit(c);
    }

    private static void skills() throws Exception {
        Map map = new Map(301);
        FakeUser a = enter(map, 10);
        a.getPlayer().setHp(3);
        byte[] r = SkillPacketCreator.getSkillCast(a.getPlayer(), 1, 1, 0, 0, 0).array();
        equal(26, r.length, "size");
        equal(3, u16(r, 2 + 16), "hp");
        equal(a.getPlayer().getMaxHp(), u16(r, 2 + 18), "maximum hp");
        equal(a.getPlayer().getMp(), u16(r, 2 + 20), "mp");
        equal(a.getPlayer().getMaxMp(), u16(r, 2 + 22), "maximum mp");
        quit(a);

        // through the predicate that FeatureLinks sets
        FakeUser[] p = party(map, 10, 10);
        FakeUser c = enter(map, 10);
        Method canAffect = SkillEffects.class.getDeclaredMethod("canAffect", Player.class, Player.class, TemplateSkill.class);
        canAffect.setAccessible(true);
        TemplateSkill t = SkillFactory.getSkills().filter(s -> s.target == 1).findFirst().get();
        equal(true, canAffect.invoke(null, p[0].getPlayer(), p[1].getPlayer(), t), "skill reaches a member");
        equal(false, canAffect.invoke(null, p[0].getPlayer(), c.getPlayer(), t), "skill doesn't reach others");
        quit(p);
        quit(c);
    }

    private static void malformed() throws Exception {
        Map map = new Map(301);
        FakeUser[] p = party(map, 10, 10, 10);
        Random rng = new Random(1);
        int[] opcodes = {126, 127, 174, 239, 240, 377, 243, 244, 245, 246, 247, 253, 254, 152};
        for (int i = 0; i < 20000; i++) {
            byte[] body = new byte[1 + rng.nextInt(30)];
            rng.nextBytes(body);
            if (rng.nextBoolean()) body[0] = (byte) rng.nextInt(2);
            try {
                send(p[rng.nextInt(3)], opcodes[rng.nextInt(opcodes.length)], body);
            } catch (ArrayIndexOutOfBoundsException e) {
                // too short; the session handler logs it
            }
        }
        for (FakeUser u : p) consistent(u);
        quit(p);
        check(Parties.get(p[0].getPlayer()) == null, "gone");
    }

    private static void board() throws Exception {
        Map map = new Map(301), other = new Map(302);
        FakeUser a = enter(map, 10), b = enter(other, 30), c = enter(map, 50);
        byte[] all = new byte[6];
        send(a, 243, all);
        check(Arrays.equals(new byte[3], a.only(243)), "empty");
        send(a, 244, named(body(), "need %s healer", 0));
        equal(0, (int) a.only(244)[0], "posted");
        a.clear();
        send(a, 244, named(body(), "again", 0));
        equal(1, (int) a.only(244)[0], "already posted");
        send(b, 246, named(body(), "x", 0));
        equal(1, (int) b.only(246)[0], "nothing to change");
        send(a, 246, named(body(), "need healer", 0));
        equal(0, (int) a.only(246)[0], "changed");

        send(b, 243, all);
        byte[] r = b.only(243);
        equal(3 + 51, r.length, "size");
        equal(1, (int) r[2], "count");
        equal(1, (int) r[3 + 4], "solo");
        equal("need healer", text(r, 3 + 5, 21), "text");
        equal(a.getPlayer().getUsername(), text(r, 3 + 26, 20), "name");
        equal(301, u16(r, 3 + 47), "map");
        equal(10, (int) r[3 + 49], "level");
        int post = new EndianReader(Arrays.copyOfRange(r, 3, 7)).readInt();
        b.clear();
        for (byte[] filter : new byte[][]{{0, 2, 0, 0, 0, 0}, {0, 0, 5, 0, 0, 0}, {0, 0, 0, 0, 21, 40}, {1, 0, 0, 0, 0, 0}}) {
            send(b, 243, filter);
            equal(0, (int) b.only(243)[2], "filtered");
            b.clear();
        }

        // from another map
        send(b, 253, named(body(), a.getPlayer().getUsername()));
        equal(b.getPlayer().getUsername(), text(a.only(253), 0, 20), "request");
        send(a, 254, named(body(1), b.getPlayer().getUsername()));
        equal(2, (int) b.only(254)[0], "refused");
        b.clear();
        send(b, 253, named(body(), a.getPlayer().getUsername()));
        send(a, 254, named(body(0), b.getPlayer().getUsername()));
        equal(0, (int) b.only(254)[0], "accepted");
        consistent(a);
        consistent(b);
        equal(a.getPlayer(), Parties.get(b.getPlayer()).getLeader(), "the poster leads");
        send(c, 247, body(post, post >> 8, post >> 16, post >> 24).array());
        r = c.only(247);
        equal(6 + 78, r.length, "size");
        equal(2, (int) r[5], "members");
        c.clear();
        send(c, 253, named(body(), b.getPlayer().getUsername()));
        equal(6, (int) c.only(254)[0], "b has no post");
        send(b, 244, named(body(), "x", 0));
        equal(3, (int) b.only(244)[0], "not the leader");

        send(a, 245);
        equal(0, (int) a.only(245)[0], "deleted");
        a.clear();
        send(a, 245);
        equal(1, (int) a.only(245)[0], "nothing to delete");
        send(a, 244, named(body(), "x", 0));
        quit(a);
        c.clear();
        send(c, 243, all);
        equal(0, (int) c.only(243)[2], "posts of players who left disappear");

        List<FakeUser> many = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            many.add(enter(map, 10));
            send(many.get(i), 244, named(body(), "t" + i, 0));
        }
        c.clear();
        send(c, 243, all);
        send(c, 243, (byte) 1, (byte) 0, (byte) 0, (byte) 0, (byte) 0, (byte) 0);
        equal(10, (int) c.of(243).get(0)[2], "first page");
        equal(2, (int) c.of(243).get(1)[2], "second page");
        equal(1, (int) c.of(243).get(1)[1], "page number");
        quit(many.toArray(new FakeUser[0]));
        quit(b, c);
    }

    private static void commands() throws Exception {
        Map map = new Map(301);
        FakeUser a = enter(map, 10);
        for (String[] c : new String[][]{{}, {"demo", "5"}, {"demo", "off"}}) {
            System.out.println("party " + String.join(" ", c) + " -> " + Commands.getCommands().get("party").handler.run(a.getPlayer(), c));
        }
        equal(0, a.count, "demo is over");
        quit(a);
        FakeUser[] p = party(map, 10, 10);
        System.out.println(Commands.getCommands().get("party").handler.run(p[0].getPlayer(), new String[]{"points", "7"}));
        equal(7, p[1].points, "points");
        quit(p);
    }

    private static void parallel(int threads, java.util.function.IntConsumer task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        List<Thread> all = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int index = i;
            Thread t = new Thread(() -> {
                try {
                    start.await();
                    task.accept(index);
                } catch (Throwable e) {
                    thrown.compareAndSet(null, e);
                }
            });
            t.setDaemon(true);
            t.start();
            all.add(t);
        }
        start.countDown();
        for (Thread t : all) {
            t.join(20000);
            check(!t.isAlive(), "deadlock");
        }
        if (thrown.get() != null) throw new AssertionError("in a thread", thrown.get());
    }

    private static void races() throws Exception {
        Map map = new Map(301), other = new Map(302);
        // one answer sent several times at once
        for (int i = 0; i < 200; i++) {
            FakeUser a = enter(map, 10), b = enter(map, 10);
            invite(a, b, 0, 0);
            parallel(3, t -> {
                try {
                    accept(b, a);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            equal(1, a.of(127).size(), "joined once");
            quit(a, b);
        }

        // everyone does everything
        FakeUser[] users = new FakeUser[8];
        for (int i = 0; i < users.length; i++) users[i] = enter(map, 10 + i);
        parallel(users.length, t -> {
            Random rng = new Random(t);
            FakeUser me = users[t];
            try {
                for (int i = 0; i < 3000; i++) {
                    FakeUser u = users[rng.nextInt(users.length)];
                    int id = u.getPlayer().getId();
                    switch (rng.nextInt(12)) {
                        case 0:
                        case 1:
                            invite(me, u, rng.nextInt(2), 0);
                            break;
                        case 2:
                        case 3:
                        case 4:
                            accept(me, u);
                            break;
                        case 5:
                            if (rng.nextInt(4) == 0) leave(me);
                            break;
                        case 6:
                            send(me, 239, (byte) id, (byte) (id >> 8));
                            send(me, 240, (byte) 0);
                            break;
                        case 7:
                            expel(me, u);
                            voteExpel(me, u, true);
                            break;
                        case 8:
                            Parties.reward(me.getPlayer(), 10);
                            send(me, 152, (byte) 0, (byte) 2);
                            send(me, 152, (byte) 1, (byte) 2, (byte) 0);
                            break;
                        case 9:
                            (rng.nextBoolean() ? map : other).addEntity(me.getPlayer());
                            break;
                        case 10:
                            me.getPlayer().setHp(1 + rng.nextInt(40));
                            tick();
                            break;
                        default:
                            if (rng.nextInt(20) == 0) {
                                Features.onGameLeave(me.getPlayer());
                                Features.onGameEnter(me.getPlayer());
                            }
                            MapDrops drops = map.getDrops();
                            MapDrops.Drop d = drops.spawn(id, 10, MapDrops.MoneyItem, 1, 113, 0);
                            if (d != null) drops.pickup(me.getPlayer(), d.index);
                    }
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        timeout();
        for (FakeUser u : users) {
            consistent(u);
            u.waiting = false;
        }
        // nothing is stuck
        for (FakeUser u : users) leave(u);
        for (FakeUser u : users) map.addEntity(u.getPlayer());
        for (FakeUser u : users) u.clear();
        invite(users[0], users[1], 0, 0);
        accept(users[1], users[0]);
        consistent(users[1]);
        equal(2, users[1].count, "a new party");
        quit(users);
        check(Arrays.stream(users).allMatch(u -> Parties.get(u.getPlayer()) == null), "all gone");
    }
}
