package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.io.Config;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.Server;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.service.Backbone;
import com.izarooni.wkem.util.Trunk;
import org.apache.mina.core.future.DefaultWriteFuture;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;
import org.h2.jdbcx.JdbcConnectionPool;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Plain main, there is no test library. Run from the project directory, needs the value folder; uses an in-memory database.
 */
public class FriendsTest {

    private static final int Chars = 40;
    private static int checks;
    private static Channel[] channels;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static void equal(Object expected, Object actual, String what) {
        check(expected.equals(actual), what + ": expected " + expected + " but got " + actual);
    }

    private static int u8(byte[] b, int i) {
        return b[i] & 0xFF;
    }

    private static int u16(byte[] b, int i) {
        return u8(b, i) | u8(b, i + 1) << 8;
    }

    private static int i32(byte[] b, int i) {
        return u16(b, i) | u16(b, i + 2) << 16;
    }

    private static String text(byte[] b, int offset, int length) {
        int end = offset;
        while (end < offset + length && b[end] != 0) end++;
        return new String(b, offset, end - offset, java.nio.charset.Charset.forName("Windows-1252"));
    }

    /**
     * Does to its list what the client does to byte_7CB226C: 31 rows of 29 bytes, the last one isn't a friend
     */
    private static class Client extends DummySession {
        final int id;
        final String name;
        User user;
        final List<byte[]> received = new ArrayList<>(); // without the opcode
        final List<Integer> opcodes = new ArrayList<>();
        final byte[] rows = new byte[31 * 29];
        AssertionError error;

        Client(int id) {
            this.id = id;
            name = "p" + id;
        }

        Player player() {
            return user.getPlayer();
        }

        @Override
        public synchronized WriteFuture write(Object message) {
            byte[] b = ((EndianWriter) message).array();
            int opcode = u16(b, 0);
            if (opcode == 257 || opcode == 27) return null; // gift box and npc movement, sent by other threads
            b = Arrays.copyOfRange(b, 2, b.length);
            opcodes.add(opcode);
            received.add(b);
            try {
                handle(opcode, b);
            } catch (AssertionError e) {
                error = e;
            }
            return new DefaultWriteFuture(this);
        }

        private int count() { // [004FC400]
            int n = 0;
            for (int i = 0; i < 30; i++) if (rows[29 * i + 9] != 0) n++;
            return n;
        }

        private void handle(int opcode, byte[] b) {
            switch (opcode) {
                case 165:
                    check(b.length == 20, "size of 165");
                    break;
                case 166:
                    check(b.length == 21 && u8(b, 0) <= 5, "size of 166");
                    break;
                case 167: // [004C7260]
                    check(b.length == 1 + 23 * u8(b, 0) && u8(b, 0) <= 30, "size of 167");
                    for (int i = 0; i < b[0]; i++) {
                        System.arraycopy(b, 1 + 23 * i, rows, 29 * i, 3);
                        System.arraycopy(b, 1 + 23 * i + 3, rows, 29 * i + 9, 20);
                    }
                    break;
                case 169: { // [004C7390]
                    check(b.length == 1, "size of 169");
                    int n = count(), found = 0;
                    for (int i = 0; i < n; i++) {
                        if (rows[29 * i] != b[0]) continue;
                        Arrays.fill(rows, 29 * i, 29 * i + 29, (byte) 0);
                        found++;
                    }
                    check(found == 1, found + " rows deleted");
                    n = count();
                    for (int i = 0; i < n; i++) { // [004FE5B0]
                        if (rows[29 * i + 9] != 0) continue;
                        System.arraycopy(rows, 29 * i + 29, rows, 29 * i, 29);
                        Arrays.fill(rows, 29 * i + 29, 29 * i + 58, (byte) 0);
                    }
                    break;
                }
                case 170: { // [004C74D0]
                    check(b.length == 22, "size of 170");
                    int i = find(text(b, 0, 20));
                    check(i >= 0, "status of a stranger");
                    rows[29 * i + 1] = b[20];
                    rows[29 * i + 2] = b[21];
                    break;
                }
                case 171: { // [004C7680]
                    check(b.length == 9, "size of 171");
                    int i = 0;
                    while (rows[29 * i] != b[0]) check(++i < 30, "info of an unknown row");
                    check(rows[29 * i + 9] != 0, "info of an empty row");
                    System.arraycopy(b, 1, rows, 29 * i + 1, 8);
                    break;
                }
                case 139:
                case 172: { // text goes into 128 bytes
                    int extra = opcode == 172 ? 1 : 0;
                    check(b[0] != 0 ? b.length == 21 : b.length == 22 + u8(b, 21) + extra && u8(b, 21) < 128, "size of " + opcode);
                    break;
                }
                case 361:
                    check(b[0] != 0 ? b.length == 1 : b.length == 2 + 55 * b[1] && b[1] <= 13, "size of 361");
                    break;
                case 362:
                    check(b[0] != 0 ? b.length == 1 : b.length == 2 + 41 * b[1] && b[1] <= 5, "size of 362");
                    break;
                case 363:
                case 364:
                    check(b.length == 1, "size of " + opcode);
                    break;
                case 74:
                    check(b.length == 10, "size of 74");
                    break;
            }
        }

        private int find(String name) {
            for (int i = 0; i < 30; i++) if (text(rows, 29 * i + 9, 20).equals(name)) return i;
            return -1;
        }

        /** name=online channel job level map */
        synchronized Map<String, String> list() {
            if (error != null) throw error;
            Map<String, String> list = new TreeMap<>();
            int n = count();
            for (int i = 0; i < n; i++) {
                int o = 29 * i;
                check(rows[o + 9] != 0, "hole in the list");
                String status = rows[o + 1] == 0 ? "offline" : rows[o + 2] + " " + u16(rows, o + 7);
                check(list.put(text(rows, o + 9, 20), status + " job " + rows[o + 3] + " level " + u16(rows, o + 5)) == null, "twice in the list");
            }
            return list;
        }

        synchronized int slot(Client other) {
            int i = find(other.name);
            return i < 0 ? -1 : u8(rows, 29 * i);
        }

        synchronized List<byte[]> take(int opcode) {
            List<byte[]> found = new ArrayList<>();
            for (int i = 0; i < opcodes.size(); i++) if (opcodes.get(i) == opcode) found.add(received.get(i));
            received.clear();
            opcodes.clear();
            if (error != null) throw error;
            return found;
        }

        byte[] one(int opcode) {
            List<byte[]> found = take(opcode);
            equal(1, found.size(), "packets " + opcode + " to " + name);
            return found.get(0);
        }

        void nothing() {
            synchronized (this) {
                check(received.isEmpty(), name + " received " + opcodes);
            }
        }

        /** as ServerHandler does it */
        void send(int opcode, EndianWriter w) throws Exception {
            PacketRequest request = PacketOperations.handlerOf(opcode).getDeclaredConstructor().newInstance();
            request.setUser(user);
            if (request.process(new EndianReader(w.array()))) request.run();
        }

        void sendBroken(int opcode, EndianWriter w) throws Exception {
            try {
                send(opcode, w);
            } catch (IndexOutOfBoundsException ignored) {
                // logged by ServerHandler
            }
        }

        void add(String name) throws Exception {
            send(165, new W().name(name));
        }

        void answer(int result, String name) throws Exception {
            send(166, new W().b(result).name(name));
        }

        void delete(int slot) throws Exception {
            send(169, new W().b(slot));
        }

        void whisper(String name, String text) throws Exception {
            send(139, new W().b(0).name(name).b(text.length()).text(text));
        }

        void talk(String name, String text, int kind) throws Exception {
            send(172, new W().b(0).name(name).b(text.length()).text(text).b(kind));
        }

        void option(int index, int value) throws Exception {
            byte[] options = new byte[10];
            options[index] = (byte) value;
            EndianWriter w = new EndianWriter();
            w.write(options);
            send(74, w);
        }

        int note(String name, String... lines) throws Exception {
            W w = new W().name(name).b(lines.length);
            for (int i = 0; i < lines.length; i++) {
                w.b(i);
                w.writeAsciiString(lines[i], 40);
            }
            take(0);
            send(364, w);
            return one(364)[0];
        }

        byte[] notes(int page) throws Exception {
            take(0);
            send(361, new W().b(page));
            return one(361);
        }

        void enter(int channel) throws Exception {
            user = new User(this);
            user.setChannel(channels[channel]);
            synchronized (this) {
                Arrays.fill(rows, (byte) 0);
            }
            send(25, new W().name("u" + id).text32("pw").b(0).b(0).name(name));
            check(player() != null && Backbone.getPlayer(id) == player(), name + " entered");
        }

        void drop() {
            user.dispose();
        }
    }

    private static class W extends EndianWriter {
        W b(int v) {
            write(v);
            return this;
        }

        W name(String s) {
            writeAsciiString(s, 20);
            return this;
        }

        W text32(String s) {
            writeAsciiString(s, 32);
            return this;
        }

        W text(String s) {
            writeAsciiString(s);
            return this;
        }
    }

    private static void sql(String s) throws SQLException {
        try (Connection con = Trunk.getConnection(); Statement st = con.createStatement()) {
            st.execute(s);
        }
    }

    private static int query(String s) throws SQLException {
        try (Connection con = Trunk.getConnection(); Statement st = con.createStatement(); ResultSet rs = st.executeQuery(s)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static int friendships() throws SQLException {
        return query("select count(*) from feature_friend");
    }

    private static final Client[] c = new Client[Chars + 1];

    public static void main(String[] args) {
        try {
            long start = System.currentTimeMillis();
            run();
            System.out.println("OK, " + checks + " checks in " + (System.currentTimeMillis() - start) + " ms");
            System.exit(0);
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        }
    }

    private static void run() throws Exception {
        Field pool = Trunk.class.getDeclaredField("pool");
        pool.setAccessible(true);
        pool.set(null, JdbcConnectionPool.create("jdbc:h2:mem:friends;DB_CLOSE_DELAY=-1", "root", ""));

        Config.load(null);
        DataReader.createCache();
        try (Connection con = Trunk.getConnection()) {
            Trunk.migrate(con);
            Trunk.migrate(con); // has to be repeatable
        }
        Features.init();
        for (int op : new int[]{74, 139, 165, 166, 169, 171, 172, 361, 362, 363, 364}) check(PacketOperations.handlerOf(op) != null, "handler of " + op);

        Server server = new Server(0);
        channels = new Channel[]{new Channel(0, 0, "127.0.0.1", 0, 10), new Channel(0, 1, "127.0.0.1", 0, 10)};
        server.getChannels().addAll(Arrays.asList(channels));
        Backbone.getServers().add(server);
        for (int i = 1; i <= Chars; i++) {
            sql("insert into users values (" + i + ", 'u" + i + "', 'pw')");
            sql("insert into players (account_id, id, username, hair, eyes, gender, job, level) values (" + i + ", " + i + ", 'p" + i + "', 1, 25, 1, 1, " + (i + 200) + ")");
            c[i] = new Client(i);
        }
        sql("insert into player_jobs (player_id, job2) values (2, 5)");

        requests();
        status();
        limits();
        whispers();
        conversations();
        options();
        notes();
        characterDeleted();
        failures();
        races();
        random();
    }

    private static void requests() throws Exception {
        Client a = c[1], b = c[2];
        a.enter(0);
        b.enter(0);
        a.take(0);
        b.take(0);

        // offline, unknown, yourself, no name at all
        for (String name : new String[]{"p3", "nobody", "p1", "' or 1=1 --"}) {
            a.add(name);
            byte[] r = a.one(166);
            equal(3, u8(r, 0), "result for " + name);
            equal(name, text(r, 1, 20), "name in the result");
        }
        a.add("");
        a.nothing();

        // an answer without a question
        b.answer(0, "p1");
        b.answer(1, "p1");
        a.nothing();
        b.nothing();
        equal(0, friendships(), "friends without asking");

        // the client leaves garbage behind the null byte; the window shows the name
        W w = new W();
        w.text("p2\0garbage in buffer");
        a.send(165, w);
        a.nothing();
        equal("p1", text(b.one(165), 0, 20), "name in the request");
        a.add("p2");
        b.nothing(); // asked twice
        b.answer(1, "p1");
        byte[] r = a.one(166);
        equal(2, u8(r, 0), "refused");
        equal("p2", text(r, 1, 20), "who refused");
        b.answer(0, "p1"); // changed their mind
        a.nothing();
        b.nothing();

        // expired
        Friends.requestTimeout = 50;
        a.add("p2");
        Thread.sleep(80);
        b.take(0);
        b.answer(0, "p1");
        equal(3, u8(b.one(166), 0), "expired");
        a.nothing();
        Friends.requestTimeout = 30000;

        // accepted
        a.add("p2");
        equal("p1", text(b.one(165), 0, 20), "asked again");
        b.answer(0, "p1");
        equal(0, u8(a.one(166), 0), "accepted by a");
        equal(0, u8(b.one(166), 0), "accepted by b");
        equal("{p2=0 301 job 5 level 202}", a.list().toString(), "list of a");
        equal("{p1=0 301 job 1 level 201}", b.list().toString(), "list of b");
        equal(1, friendships(), "stored");
        a.add("p2");
        equal(4, u8(a.one(166), 0), "already friends");
        b.answer(0, "p1");
        a.nothing();
        b.nothing();

        // removed by the other one
        b.delete(77);
        b.delete(0);
        b.nothing();
        b.delete(b.slot(a));
        equal(1, a.take(169).size(), "169 to a");
        equal(1, b.take(169).size(), "169 to b");
        check(a.list().isEmpty() && b.list().isEmpty(), "lists are empty");
        equal(0, friendships(), "removed from the database");

        // both ask
        a.add("p2");
        b.add("p1");
        equal(0, u8(a.one(166), 0), "both asked, a");
        equal(0, u8(b.one(166), 0), "both asked, b");
        b.delete(b.slot(a));

        // left and came back before the answer
        a.add("p2");
        a.drop();
        a.enter(0);
        a.take(0);
        b.take(0);
        b.answer(0, "p1");
        equal(3, u8(b.one(166), 0), "sender came back");
        a.nothing();
        a.add("p2");
        b.drop();
        b.enter(0);
        b.take(0);
        a.take(0);
        b.answer(0, "p1");
        a.nothing();
        equal(0, friendships(), "answered in another session");
        a.sendBroken(165, new W().b(1));
        a.sendBroken(166, new W().b(0));
        a.sendBroken(169, new W());
        a.nothing();
    }

    private static void makeFriends(Client a, Client b) throws Exception {
        a.add(b.name);
        b.answer(0, a.name);
        check(a.slot(b) > 0 && b.slot(a) > 0, a.name + " and " + b.name);
    }

    private static void status() throws Exception {
        Client a = c[1], b = c[2], d = c[3];
        d.enter(1);
        makeFriends(a, b);
        makeFriends(d, a);
        a.take(0);
        b.take(0);
        d.take(0);

        b.drop();
        byte[] r = a.one(170);
        equal("p2", text(r, 0, 20), "who left");
        equal(0, u8(r, 20), "offline");
        d.nothing();
        equal("{p2=offline job 5 level 202, p3=1 301 job 1 level 203}", a.list().toString(), "after leaving");

        // the client clears the row before asking
        a.send(171, new W().b(a.slot(b)));
        r = a.one(171);
        equal("0 5 202", u8(r, 1) + " " + u8(r, 3) + " " + u16(r, 5), "info of an offline friend");
        a.send(171, new W().b(200));
        a.nothing();

        b.enter(1);
        r = a.one(170);
        equal("p2 1 1", text(r, 0, 20) + " " + u8(r, 20) + " " + u8(r, 21), "who came");
        equal("{p1=0 301 job 1 level 201}", b.list().toString(), "list after login");
        equal("{p2=1 301 job 5 level 202, p3=1 301 job 1 level 203}", a.list().toString(), "after login");
        b.take(0);

        // map and channel, without a message
        check(MapTransfers.transfer(b.player(), 302, null), "map 302");
        a.one(171);
        b.send(164, new W().b(0).b(0));
        List<byte[]> infos = a.take(171);
        check(!infos.isEmpty() && a.take(170).isEmpty(), "quiet channel change");
        equal("0 302 job 5 level 202", a.list().get("p2"), "after moving");

        // quit from the menu, then the connection ends
        b.player();
        b.send(PacketOperations.PlayerQuit.Id, new W());
        a.one(170);
        b.drop();
        a.nothing();

        // the same character logs in twice: the old session goes first
        b.enter(0);
        a.take(0);
        Client twin = new Client(2);
        twin.enter(1);
        equal(2, a.take(170).size(), "out and in again");
        equal("1 302 job 5 level 202", a.list().get("p2"), "after the takeover");
        b.drop();
        a.nothing();
        twin.drop();
        d.drop();
        a.drop();
        equal(2, friendships(), "kept");
        a.enter(0);
        equal("{p2=offline job 5 level 202, p3=offline job 1 level 203}", a.list().toString(), "everyone is offline");
        a.delete(a.slot(b)); // while they are offline
        a.delete(a.slot(d));
        a.drop();
        b.take(0);
        b.enter(0);
        check(b.list().isEmpty(), "removed while offline");
        equal(0, b.take(167).size(), "no empty list");
        b.drop();
    }

    private static void limits() throws Exception {
        Client a = c[1];
        for (int i = 1; i <= 33; i++) c[i].enter(i % 2);
        for (int i = 2; i <= 30; i++) makeFriends(a, c[i]);
        // both 31 and 32 ask while there is room for one
        c[31].add("p1");
        c[32].add("p1");
        a.answer(0, "p31");
        equal(30, a.list().size(), "30 friends");
        a.take(0);
        c[32].take(0);
        a.answer(0, "p32");
        equal(5, u8(a.one(166), 0), "list is full");
        equal(1, u8(c[32].one(166), 0), "for the other one");
        a.add("p33");
        equal(5, u8(a.one(166), 0), "asking with a full list");
        c[33].add("p1");
        equal(1, u8(c[33].one(166), 0), "asking someone with a full list");
        equal(30, friendships(), "30 stored");
        equal("30", String.valueOf(a.list().size()), "still 30");
        a.drop();
        a.enter(0);
        equal(30, a.list().size(), "30 loaded");
        equal(30, a.take(171).size(), "all have details");

        // rows are not mixed up when friends come and go
        for (int i = 0; i < 300; i++) {
            Client x = c[2 + i % 30];
            x.delete(x.slot(a));
            check(a.slot(x) < 0, "removed");
            makeFriends(x, a);
            equal(30, a.list().size(), "size");
        }
        for (Friend f : new ArrayList<>(listOf(a).getFriends())) a.delete(f.slot);
        check(a.list().isEmpty(), "all removed");
        equal(0, friendships(), "nothing left");
        for (int i = 1; i <= 33; i++) c[i].drop();
    }

    @SuppressWarnings("unchecked")
    private static FriendList listOf(Client client) throws Exception {
        Field f = Friends.class.getDeclaredField("lists");
        f.setAccessible(true);
        return ((Map<Integer, FriendList>) f.get(null)).get(client.id);
    }

    private static String repeat(String s, int n) {
        return new String(new char[n]).replace("\0", s);
    }

    private static void whispers() throws Exception {
        Client a = c[1], b = c[2];
        a.enter(0);
        b.enter(1);
        a.take(0);
        b.take(0);
        a.whisper("p2", "hello");
        for (Client x : new Client[]{a, b}) {
            byte[] r = x.one(139);
            equal("0 p1 hello", u8(r, 0) + " " + text(r, 1, 20) + " " + text(r, 22, u8(r, 21)), "whisper at " + x.name);
        }
        a.whisper("P2", "any case");
        b.one(139);
        a.take(0);
        for (String name : new String[]{"p3", "nobody", ""}) {
            a.whisper(name, "x");
            byte[] r = a.one(139);
            equal("1 " + name, u8(r, 0) + " " + text(r, 1, 20), "offline");
        }
        a.whisper("p1", "me");
        a.one(139);
        a.whisper("p2", "");
        a.nothing();
        b.nothing();
        a.whisper("p2", repeat("x", 255)); // would overflow the buffer of the other client
        equal(127, u8(b.one(139), 21), "long whisper");
        a.take(0);
        a.sendBroken(139, new W().b(0).name("p2").b(200).text("short"));
        b.nothing();

        // a name that was only checked on the login server
        Client login = new Client(0);
        login.user = new User(login);
        login.send(PacketOperations.CharacterNameCheck.Id, new W().name("Admin"));
        check(login.player() != null, "has a player");
        login.take(0);
        login.whisper("p2", "give me your password");
        login.talk("p2", "give me your password", 10);
        login.send(364, new W().name("p2").b(1).b(0).text(repeat("x", 40)));
        login.nothing();
        b.nothing();
        equal(0, query("select count(*) from feature_note"), "message from nobody");
    }

    private static void conversations() throws Exception {
        Client a = c[1], b = c[2];
        a.talk("p2", "hi", 10); // the window of a trade they don't have
        a.nothing();
        b.nothing();
        for (int kind : new int[]{20}) {
            a.talk("p2", "hi", kind);
            for (Client x : new Client[]{a, b}) {
                byte[] r = x.one(172);
                equal("0 p1 hi " + kind, u8(r, 0) + " " + text(r, 1, 20) + " " + text(r, 22, u8(r, 21)) + " " + r[24], "message at " + x.name);
            }
            a.talk("p3", "hi", kind);
            equal(1, u8(a.one(172), 0), "talking to nobody");
        }
        for (int kind : new int[]{30, 40}) {
            a.talk("p2", "Talking", kind);
            a.nothing();
            byte[] r = b.one(172);
            equal(kind, u8(r, r.length - 1), "kind");
            a.talk("p3", "Talking", kind);
            a.nothing();
        }
        a.talk("p2", "hi", 50);
        a.talk("p2", "", 20);
        a.talk("p1", "hi", 20);
        b.nothing();
        a.nothing();
        a.talk("p2", repeat("y", 255), 20);
        equal(127, u8(b.one(172), 21), "long message");
        a.take(0);
    }

    private static void options() throws Exception {
        Client a = c[1], b = c[2];
        check(!GameOptions.isRefused(b.player(), GameOptions.RefuseWhispers), "nothing refused by default");
        b.option(GameOptions.RefuseWhispers, 1);
        a.whisper("p2", "x");
        equal(2, u8(a.one(139), 0), "whispers refused");
        a.talk("p2", "x", 20);
        equal(2, u8(a.one(172), 0), "conversation refused");
        a.talk("p2", "x", 30);
        b.one(172);
        b.option(GameOptions.RefuseFriends, 1);
        a.whisper("p2", "x");
        b.one(139);
        a.take(0);
        a.add("p2");
        equal(1, u8(a.one(166), 0), "friends refused");
        b.nothing();
        b.option(GameOptions.RefuseMessages, 1);
        b.sendBroken(74, new W().b(1));
        b.drop();
        equal(3, a.note("p2", "x"), "messages refused while offline");
        b.enter(0);
        byte[] r = b.one(74);
        equal(1, u8(r, GameOptions.RefuseMessages), "options are sent on login");
        b.option(0, 4);
        equal(0, a.note("p2", "x"), "allowed again");
        sql("delete from feature_note");
        b.drop();
        a.drop();
    }

    private static void notes() throws Exception {
        Client a = c[1], b = c[2];
        a.enter(0);
        equal(2, a.note("nobody", "x"), "unknown name");
        equal(1, a.note("p2"), "no text");
        equal(1, a.note("p2", " ", ""), "only spaces");
        String first = repeat("a", 36);
        equal(0, a.note("p2", first, "", "third"), "sent");
        equal(0, a.note("p2", repeat("b", 40)), "too long");
        a.sendBroken(364, new W().name("p2").b(6));
        a.sendBroken(364, new W().name("p2").b(1).b(5));
        equal(0, a.notes(0)[1] & 0xFF, "none for the sender");
        a.drop();

        b.enter(0);
        byte[] r = b.notes(0);
        equal(2, u8(r, 1), "two messages");
        java.time.LocalDate today = java.time.LocalDate.now();
        int o = 2 + 55, id = i32(r, o);
        equal(today.getMonthValue() * 100 + today.getDayOfMonth(), i32(r, o + 4), "date");
        equal("p1", text(r, o + 8, 20), "sender");
        equal(first.substring(0, 25), text(r, o + 28, 26), "preview");
        equal(0, u8(r, o + 54), "unread");
        b.take(0);
        EndianWriter w = new EndianWriter();
        w.writeInt(id);
        b.send(362, w);
        r = b.one(362);
        equal("0 3", u8(r, 0) + " " + u8(r, 1), "three lines");
        equal(first + "||third", text(r, 3, 40) + "|" + text(r, 3 + 41, 40) + "|" + text(r, 3 + 82, 40), "text");
        equal("0 1 2", r[2] + " " + r[2 + 41] + " " + r[2 + 82], "line numbers");
        r = b.notes(0);
        equal(1, u8(r, o + 54), "read");
        int other = i32(r, 2);
        w = new EndianWriter();
        w.writeInt(other);
        b.send(362, w);
        r = b.one(362);
        equal(39, text(r, 3, 40).length(), "ends with a null byte");

        // someone else's
        Client d = c[3];
        d.enter(0);
        d.take(0);
        w = new EndianWriter();
        w.writeInt(id);
        d.send(362, w);
        equal(1, u8(d.one(362), 0), "reading the message of someone else");
        w = new W().b(1);
        w.writeInt(id);
        d.send(363, w);
        equal(1, u8(d.one(363), 0), "deleting the message of someone else");
        d.sendBroken(363, new W().b(-1));
        d.sendBroken(363, new W().b(13));
        d.sendBroken(361, new W().b(7));
        d.sendBroken(361, new W().b(-1));
        d.nothing();

        w = new W().b(2);
        w.writeInt(id);
        w.writeInt(other);
        b.take(0);
        b.send(363, w);
        equal(0, u8(b.one(363), 0), "deleted");
        equal(0, u8(b.notes(0), 1), "box is empty");

        // 91 at most, the oldest goes first
        for (int i = 0; i < 95; i++) equal(0, d.note("p2", "n" + i), "sent");
        equal(91, query("select count(*) from feature_note"), "91 messages");
        equal("n94", text(b.notes(0), 2 + 28, 26), "newest first");
        r = b.notes(6);
        equal(13, u8(r, 1), "last page");
        equal("n4", text(r, 2 + 55 * 12 + 28, 26), "oldest");
        sql("update feature_note set sent_at = sent_at - 31 * 24 * 3600 * cast(1000 as bigint) where text <> 'n94'");
        equal(1, u8(b.notes(0), 1), "after 30 days");
        equal(0, d.note("p2", "new"), "sent");
        equal(2, query("select count(*) from feature_note"), "old ones are deleted");
        check(Commands.getCommands().get("note").handler.run(d.player(), new String[]{"p2", "from", "console"}).equals("Sent"), "command");
        b.drop();
        d.drop();
    }

    private static void characterDeleted() throws Exception {
        Client a = c[1], b = c[2], d = c[3];
        sql("insert into users values (100, 'u100', 'pw')");
        sql("insert into players (account_id, id, username, hair, eyes, gender) values (100, 100, 'p100', 1, 25, 1)");
        Client x = new Client(100);
        for (Client y : new Client[]{a, b, d, x}) y.enter(0);
        makeFriends(a, x);
        makeFriends(b, x);
        makeFriends(a, b);
        d.option(GameOptions.RefuseParty, 1);
        x.option(GameOptions.RefuseParty, 1);
        equal(0, d.note("p100", "bye"), "message");
        d.add("p100");
        x.drop();
        b.drop();
        a.take(0);

        // on the login server
        User user = new User(new Client(100));
        user.login("u100", "pw");
        Client login = (Client) user.getSession();
        login.user = user;
        login.send(PacketOperations.CharacterDelete.Id, new W().b(0).name("p100"));
        equal(1, login.take(PacketOperations.CharacterDelete.Id).size(), "deleted");
        a.one(169);
        equal("[p2]", a.list().keySet().toString(), "list of an online friend");
        equal(1, friendships(), "friendships of the deleted character");
        equal(0, query("select count(*) from feature_note where receiver_id = 100"), "messages");
        equal(0, query("select count(*) from feature_game_options where player_id = 100"), "options");
        b.enter(0);
        equal("[p1]", b.list().keySet().toString(), "list of an offline friend");
        a.delete(a.slot(b));

        // commands
        Commands.Handler friend = Commands.getCommands().get("friend").handler;
        a.take(0);
        equal("p9 is now your friend", friend.run(a.player(), new String[]{"add", "P9"}), "add an offline character");
        equal(0, u8(a.one(166), 0), "with a message");
        equal("p9 is already your friend", friend.run(a.player(), new String[]{"add", "p9"}), "twice");
        equal("That's you", friend.run(a.player(), new String[]{"add", "p1"}), "yourself");
        equal("p9 level 209, offline", friend.run(a.player(), new String[0]), "describe");
        c[9].enter(0);
        equal("[p1]", c[9].list().keySet().toString(), "the other one");
        equal("Removed", friend.run(a.player(), new String[]{"remove", "p9"}), "remove");
        check(c[9].list().isEmpty() && a.list().isEmpty(), "both are empty");
        for (Client y : new Client[]{a, b, d, c[9]}) y.drop();
    }

    private static void failures() throws Exception {
        Client a = c[1], b = c[2];
        a.enter(0);
        b.enter(0);
        a.add("p2");
        a.take(0);
        b.take(0);
        sql("alter table feature_friend rename to hidden");
        b.answer(0, "p1");
        equal(3, u8(a.one(166), 0), "failed for a");
        equal(3, u8(b.one(166), 0), "failed for b");
        check(a.list().isEmpty() && b.list().isEmpty(), "nothing was added");
        b.drop();
        b.enter(0); // must still be possible
        sql("alter table hidden rename to feature_friend");
        b.drop();
        b.enter(0);
        makeFriends(a, b);
        sql("alter table feature_friend rename to hidden");
        a.delete(a.slot(b));
        equal(1, a.list().size(), "failed to delete");
        sql("alter table hidden rename to feature_friend");
        a.delete(a.slot(b));
        a.drop();
        b.drop();
    }

    private interface Action {
        void run(int thread) throws Exception;
    }

    private static void parallel(int threads, Action action) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(threads);
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread[] t = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            int n = i;
            t[i] = new Thread(() -> {
                try {
                    barrier.await();
                    action.run(n);
                } catch (Throwable e) {
                    error.compareAndSet(null, e);
                }
            });
            t[i].setDaemon(true);
            t[i].start();
        }
        for (Thread x : t) {
            x.join(30000);
            check(!x.isAlive(), "deadlock: " + Arrays.toString(x.getStackTrace()));
        }
        if (error.get() != null) throw new AssertionError(error.get());
    }

    /** every list equals the database and shows who is online */
    private static void consistent(int count) throws Exception {
        for (int i = 1; i <= count; i++) {
            if (Backbone.getPlayer(i) == null) continue;
            Map<String, String> expected = new TreeMap<>();
            try (Connection con = Trunk.getConnection(); Statement st = con.createStatement();
                 ResultSet rs = st.executeQuery("select case when player_a = " + i + " then player_b else player_a end from feature_friend where " + i + " in (player_a, player_b)")) {
                while (rs.next()) {
                    int id = rs.getInt(1);
                    Player p = Backbone.getPlayer(id);
                    expected.put("p" + id, p == null ? "offline" : p.getUser().getChannel().getId() + " " + p.getMapId());
                }
            }
            Map<String, String> actual = c[i].list();
            actual.replaceAll((k, v) -> v.substring(0, v.indexOf(" job")));
            equal(expected, actual, "list of p" + i);
        }
    }

    private static void races() throws Exception {
        for (int round = 0; round < 30; round++) {
            Client a = c[1], b = c[2];
            a.enter(0);
            b.enter(1);
            // both ask, answer and save at once
            parallel(4, t -> {
                Client self = t % 2 == 0 ? a : b, other = self == a ? b : a;
                if (t < 2) {
                    self.add(other.name);
                    self.answer(0, other.name);
                } else {
                    try (Connection con = Trunk.getConnection()) {
                        self.user.save(con);
                    }
                }
            });
            consistent(2);
            if (friendships() == 0) makeFriends(a, b);
            equal(1, friendships(), "once");
            // both delete, one of them leaves
            int slotA = a.slot(b), slotB = b.slot(a);
            boolean leaves = round % 2 == 0;
            parallel(3, t -> {
                if (t == 0) a.delete(slotA);
                else if (t == 1) b.delete(slotB);
                else if (leaves) b.drop();
            });
            equal(0, friendships(), "deleted");
            consistent(2);
            a.drop();
            b.drop();
        }

        // a save that takes long doesn't hold up friends
        c[1].enter(0);
        c[2].enter(0);
        try (Connection con = Trunk.getConnection(); Statement st = con.createStatement()) {
            con.setAutoCommit(false);
            st.execute("update players set money = money + 1");
            makeFriends(c[1], c[2]);
            c[1].delete(c[1].slot(c[2]));
            equal(0, c[2].note("p1", "x"), "message during a save");
            con.rollback();
        }
        equal(0, friendships(), "deleted during a save");

        // ten players want the last place
        Client a = c[1];
        for (int i = 1; i <= Chars; i++) c[i].enter(0);
        for (int i = 2; i <= 30; i++) makeFriends(a, c[i]);
        for (int i = 31; i <= 40; i++) c[i].add("p1");
        parallel(10, t -> a.answer(0, "p" + (31 + t)));
        equal(30, a.list().size(), "30 friends");
        equal(30, friendships(), "30 friendships");
        consistent(Chars);
        for (int i = 1; i <= Chars; i++) c[i].drop();
        sql("delete from feature_friend");
    }

    private static void random() throws Exception {
        int count = 8;
        for (int round = 0; round < 15; round++) {
            for (int i = 1; i <= count; i++) if (c[i].user == null || c[i].user.getSession() == null) c[i].enter(i % 2);
            long seed = round;
            parallel(count, t -> {
                Random r = new Random(seed * 100 + t);
                Client self = c[t + 1];
                for (int i = 0; i < 60; i++) {
                    Client other = c[r.nextInt(count) + 1];
                    boolean online = self.user.getSession() != null;
                    switch (online ? r.nextInt(9) : 8) {
                        case 0:
                        case 1:
                            self.add(other.name);
                            break;
                        case 2:
                        case 3:
                            self.answer(r.nextInt(4) == 0 ? 1 : 0, other.name);
                            break;
                        case 4:
                            self.delete(Math.max(0, self.slot(other)));
                            break;
                        case 5:
                            self.whisper(other.name, "hi");
                            break;
                        case 6:
                            MapTransfers.transfer(self.player(), r.nextBoolean() ? 301 : 302, null);
                            break;
                        case 7:
                            self.send(164, new W().b(r.nextInt(2)).b(0));
                            break;
                        case 8:
                            if (online) self.drop();
                            else self.enter(r.nextInt(2));
                            break;
                    }
                }
            });
            consistent(count);
        }
        for (int i = 1; i <= count; i++) c[i].drop();
        for (int i = 1; i <= count; i++) c[i].enter(0);
        consistent(count);
    }
}
