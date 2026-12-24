package com.izarooni.wkem.feature.guild;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PlayerDeleteRequest;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.io.Config;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.server.Server;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.service.Backbone;
import com.izarooni.wkem.service.ServerHandler;
import com.izarooni.wkem.util.ScriptRunner;
import com.izarooni.wkem.util.Trunk;
import org.apache.mina.core.future.DefaultWriteFuture;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;
import org.h2.jdbcx.JdbcConnectionPool;

import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.Charset;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.DeflaterOutputStream;

/**
 * Drives the packet handlers through {@link ServerHandler} with an in-memory database. Run from the project directory.
 */
public class GuildTest {

    private static final int Stone = 1675;
    private static int checks;
    private static Channel channel, otherChannel;

    private static synchronized void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static void equal(Object expected, Object actual, String what) {
        check(expected.equals(actual), what + ": expected " + expected + " but got " + actual);
    }

    /**
     * Keeps what the client would, reading every packet at the client's offsets
     */
    private static class Client extends DummySession {
        final List<byte[]> received = new ArrayList<>();
        final LinkedHashMap<String, String> members = new LinkedHashMap<>(); // name to "grade level job title online"
        final TreeMap<Integer, String> names = new TreeMap<>(); // above players
        boolean loaded;
        String guild = "", notice = "";
        String error; // an exception wouldn't reach the test
        User user;
        ServerHandler handler;

        static int u8(byte[] b, int i) {
            return b[2 + i] & 0xFF;
        }

        static int u16(byte[] b, int i) {
            return u8(b, i) | u8(b, i + 1) << 8;
        }

        static int opcode(byte[] b) {
            return u16(b, -2);
        }

        /**
         * A string in a buffer that must be terminated
         */
        static String string(byte[] b, int i, int size) {
            String s = new String(b, 2 + i, size, Charset.forName("Windows-1252"));
            int end = s.indexOf('\0');
            check(end >= 0, "terminator in " + opcode(b));
            check(s.substring(end).chars().allMatch(c -> c == 0), "padding in " + opcode(b));
            return s.substring(0, end);
        }

        @Override
        public synchronized WriteFuture write(Object message) {
            byte[] b = ((EndianWriter) message).array();
            received.add(b);
            try {
                apply(b);
            } catch (Throwable t) {
                if (error == null) error = opcode(b) + ": " + t;
            }
            return new DefaultWriteFuture(this);
        }

        private static void size(byte[] b, int expected) {
            equal(expected, b.length - 2, "body size of " + opcode(b));
        }

        private String[] member(byte[] b, int at) {
            String name = string(b, at, 20);
            check(members.containsKey(name), "Guild: Pointer Error, " + name + " in " + opcode(b));
            return members.get(name).split(" ", -1);
        }

        private void set(byte[] b, int at, int field, Object value) {
            String[] m = member(b, at);
            m[field] = value.toString();
            members.put(string(b, at, 20), String.join(" ", m));
        }

        private void clear() {
            guild = notice = "";
            members.clear();
            loaded = false;
        }

        private void apply(byte[] b) {
            switch (opcode(b)) {
                case 201: case 202: case 210: case 211: case 213: case 221:
                    size(b, 1);
                    if (opcode(b) == 210 && u8(b, 0) == 0) clear();
                    break;
                case 203: {
                    int length = u8(b, 0);
                    check(length >= 1 && length <= 61, "notice size");
                    notice = string(b, 1, length);
                    int count = u8(b, 1 + length);
                    check(count <= 100, "members");
                    size(b, 2 + length + count * 38);
                    members.clear();
                    for (int i = 0, at = 2 + length; i < count; i++, at += 38) {
                        checkDate(b, at + 4);
                        members.put(string(b, at + 7, 20), record(b, at, string(b, at + 27, 11)));
                    }
                    loaded = true;
                    break;
                }
                case 205:
                    size(b, 37);
                    string(b, 0, 20);
                    string(b, 20, 17);
                    break;
                case 206: case 208: case 219:
                    size(b, 21);
                    string(b, 1, 20);
                    break;
                case 207:
                    size(b, 28);
                    if (!loaded) break;
                    equal(members.size() + 1, u8(b, 0), "index of the new member");
                    checkDate(b, 1 + 4);
                    members.put(string(b, 1 + 7, 20), record(b, 1, ""));
                    break;
                case 209:
                    size(b, 31);
                    if (loaded) set(b, 0, 3, string(b, 20, 11));
                    break;
                case 212:
                    size(b, 21);
                    if (!loaded) break;
                    member(b, 1);
                    if (string(b, 1, 20).equals(user.getPlayer().getUsername())) clear();
                    else members.remove(string(b, 1, 20));
                    break;
                case 214:
                    size(b, 17);
                    if (loaded && string(b, 0, 17).equals(guild)) clear();
                    break;
                case 215:
                    size(b, 1 + u8(b, 0));
                    check(u8(b, 0) <= 61, "notice size");
                    if (loaded) notice = string(b, 1, u8(b, 0));
                    break;
                case 216:
                    size(b, 22);
                    string(b, 2, 20);
                    break;
                case 217:
                    size(b, 21);
                    if (loaded) set(b, 1, 0, u8(b, 0));
                    break;
                case 218:
                    size(b, 20);
                    string(b, 0, 20);
                    break;
                case 220:
                    size(b, 40);
                    if (!loaded) break;
                    set(b, 0, 0, 1);
                    set(b, 20, 0, 5);
                    break;
                case 222:
                    size(b, 2 + u16(b, 0) * 20);
                    for (int i = 0; i < u16(b, 0); i++) {
                        equal(0, u8(b, 2 + i * 20 + 2), "mark version");
                        names.put(u16(b, 2 + i * 20), string(b, 2 + i * 20 + 3, 17));
                    }
                    break;
                case 228:
                    size(b, 20);
                    names.put(u16(b, 0), string(b, 3, 17));
                    break;
                case 229:
                    size(b, 2);
                    names.remove(u16(b, 0));
                    break;
                case 223:
                    size(b, 21);
                    if (loaded) set(b, 1, 4, u8(b, 0) == 0 ? 1 : 0);
                    break;
                case 224:
                    size(b, 1 + u8(b, 0));
                    check(u8(b, 0) <= 127, "chat size");
                    break;
                case 225:
                    size(b, 20);
                    if (string(b, 0, 17).isEmpty()) clear();
                    else {
                        checkDate(b, 17);
                        guild = string(b, 0, 17);
                    }
                    break;
                case 226:
                    size(b, 21);
                    if (loaded) set(b, 1, 1, u8(b, 0));
                    break;
                case 227:
                    size(b, 21);
                    if (loaded) set(b, 1, 2, u8(b, 0));
                    break;
                case 238:
                    size(b, 5);
                    break;
                case 41:
                    names.remove(u16(b, 0));
                    break;
                case 26: case 60:
                    names.clear();
                    break;
            }
        }

        private static void checkDate(byte[] b, int at) {
            equal(LocalDate.now(), LocalDate.of(2000 + u8(b, at), u8(b, at + 1), u8(b, at + 2)), "date");
        }

        private static String record(byte[] b, int at, String title) {
            return u8(b, at + 1) + " " + u8(b, at + 2) + " " + u8(b, at + 3) + " " + title + " " + u8(b, at);
        }

        /**
         * @return packets received by this client in reply
         */
        List<byte[]> send(EndianWriter w) throws Exception {
            synchronized (this) {
                received.clear();
            }
            handler.messageReceived(this, new EndianReader(w.array()));
            GuildSender.flush();
            return getReceived();
        }

        synchronized List<byte[]> getReceived() {
            return new ArrayList<>(received);
        }

        int result(EndianWriter w, int opcode) throws Exception {
            return u8(find(send(w), opcode), 0);
        }

        Player player() {
            return user.getPlayer();
        }
    }

    private static byte[] find(List<byte[]> packets, int opcode) {
        for (byte[] b : packets) if (Client.opcode(b) == opcode) return b;
        throw new AssertionError("no packet " + opcode);
    }

    private static boolean has(List<byte[]> packets, int opcode) {
        return packets.stream().anyMatch(b -> Client.opcode(b) == opcode);
    }

    private static void clear(Client... clients) throws Exception {
        GuildSender.flush();
        for (Client c : clients) {
            synchronized (c) {
                c.received.clear();
            }
        }
    }

    // region requests
    private static EndianWriter request(int opcode) {
        EndianWriter w = new EndianWriter();
        w.writeShort(opcode);
        w.skip(4);
        return w;
    }

    private static EndianWriter named(int opcode, String name, int size) {
        EndianWriter w = request(opcode);
        w.writeAsciiString(name, size);
        return w;
    }

    private static EndianWriter create(String name, int slot, int item) {
        EndianWriter w = named(202, name, 17);
        w.write(1);
        w.write(slot);
        w.writeShort(item);
        return w;
    }

    private static EndianWriter invite(String name, String guild) {
        EndianWriter w = named(205, name, 20);
        w.writeAsciiString(guild, 17);
        return w;
    }

    private static EndianWriter answer(int opcode, int answer, String name) {
        EndianWriter w = request(opcode);
        w.write(answer);
        w.writeAsciiString(name, 20);
        return w;
    }

    private static EndianWriter title(String name, String title) {
        EndianWriter w = named(208, name, 20);
        w.writeAsciiString(title, 11);
        return w;
    }

    private static EndianWriter notice(String text) {
        EndianWriter w = request(215);
        w.write(text.length() + 1);
        w.writeAsciiString(text, text.length() + 1);
        return w;
    }

    private static EndianWriter chat(String text, String... names) {
        EndianWriter w = request(224);
        w.write(text.length());
        w.writeAsciiString(text);
        w.write(names.length);
        for (String name : names) w.writeAsciiString(name, 20);
        return w;
    }

    private static EndianWriter mark(int size) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream d = new DeflaterOutputStream(out)) {
            d.write(new byte[size]);
        }
        EndianWriter w = request(221);
        w.write(out.toByteArray());
        return w;
    }
    // endregion

    private static void sql(String s) throws Exception {
        try (Connection con = Trunk.getConnection(); Statement st = con.createStatement()) {
            st.execute(s);
        }
    }

    private static int number(String s) throws Exception {
        try (Connection con = Trunk.getConnection(); Statement st = con.createStatement(); ResultSet rs = st.executeQuery(s)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static Client login(Channel channel, String name) throws Exception {
        Client c = new Client();
        c.handler = new ServerHandler(channel);
        c.handler.sessionCreated(c);
        c.user = (User) c.getAttribute(User.SessionAttribute);
        EndianWriter w = request(25);
        w.writeAsciiString("acc" + name, 20);
        w.writeAsciiString("password", 32);
        w.write(0);
        w.write(0);
        w.writeAsciiString(name, 20);
        c.send(w);
        check(c.user.getPlayer() != null, "login of " + name);
        return c;
    }

    private static void logout(Client c) throws Exception {
        c.handler.sessionClosed(c);
        GuildSender.flush();
    }

    private static void addPlayer(String name, int level) throws Exception {
        sql("insert into users (username, password) values ('acc" + name + "', 'password')");
        sql("insert into players (account_id, username, hair, eyes, gender, job, level) values " +
                "((select id from users where username = 'acc" + name + "'), '" + name + "', 1, 25, 1, 1, " + level + ")");
    }

    private static int idOf(String name) throws Exception {
        return number("select id from players where username = '" + name + "'");
    }

    private static int slotOfStone(Player player) {
        Storage storage = player.getStorage().get(StorageType.Item);
        for (int i = 0; i < storage.getCapacity(); i++) {
            Item item = storage.getItem(i);
            if (item != null && item.getId() == Stone) return i;
        }
        throw new AssertionError("no stone");
    }

    private static void join(Client inviter, Client target) throws Exception {
        clear(target);
        inviter.send(invite(target.player().getUsername(), inviter.guild));
        byte[] offer = find(target.getReceived(), 205);
        equal(inviter.player().getUsername(), Client.string(offer, 0, 20), "inviter");
        equal(inviter.guild, Client.string(offer, 20, 17), "invited to");
        clear(inviter);
        target.send(answer(206, 0, inviter.player().getUsername()));
        equal(0, Client.u8(find(inviter.getReceived(), 206), 0), "accepted");
        equal(inviter.guild, target.guild, "guild of the new member");
    }

    /**
     * What the clients have must be what a client gets that logs in now, and what is stored
     */
    private static void sync(Client... clients) throws Exception {
        GuildSender.flush();
        for (Client c : clients) {
            String name = c.player().getUsername();
            check(c.error == null, name + ": " + c.error);
            GuildMember m = Guilds.get(c.player());
            equal(m == null ? "" : m.guild.name, c.guild, "guild of " + name);
            equal(m != null, c.loaded, "list of " + name);
            int rows = number("select count(*) from guild_members where player_id = " + c.player().getId());
            equal(m == null ? 0 : 1, rows, "row of " + name);
            for (Client other : clients) {
                if (other.player().getMap() != c.player().getMap()) continue;
                equal(Guilds.getName(other.player()), c.names.getOrDefault(other.player().getId(), ""), name + " sees the guild of " + other.player().getUsername());
            }
            if (m == null) continue;
            equal(m.guild.notice, c.notice, "notice of " + name);
            equal(m.guild.members.size(), c.members.size(), "members of " + name);
            for (GuildMember o : m.guild.members) {
                String[] s = c.members.get(o.name).split(" ", -1);
                equal(o.grade + " " + o.level + " " + o.job + " " + o.title, String.join(" ", Arrays.copyOf(s, 4)), name + " knows " + o.name);
                equal(Guilds.isOnline(o) ? "1" : "0", s[4], name + " knows whether is online: " + o.name);
                equal(1, number(String.format("select count(*) from guild_members m join guilds g on g.id = m.guild_id where player_id = %d " +
                        "and grade = %d and title = '%s' and g.name = '%s' and g.notice = '%s'", o.playerID, o.grade, o.title, o.guild.name, o.guild.notice)), "stored " + o);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        try {
            run();
            System.out.println("PASSED " + checks + " checks");
            System.exit(0);
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        }
    }

    private static void run() throws Exception {
        Field pool = Trunk.class.getDeclaredField("pool");
        pool.setAccessible(true);
        pool.set(null, JdbcConnectionPool.create("jdbc:h2:mem:guild;DB_CLOSE_DELAY=-1", "root", ""));
        Config.load(null);
        DataReader.createCache();
        try (Connection con = Trunk.getConnection()) {
            Trunk.migrate(con);
            for (String script : new GuildFeature().migrations()) { // must be repeatable
                try (InputStreamReader r = new InputStreamReader(GuildTest.class.getClassLoader().getResourceAsStream(script))) {
                    ScriptRunner.eval(con, r);
                }
            }
        }
        Features.init();
        channel = new Channel(0, 0, "127.0.0.1", 0, 10); // any free port
        otherChannel = new Channel(0, 1, "127.0.0.1", 0, 10);
        Server server = new Server(0);
        server.getChannels().addAll(List.of(channel, otherChannel));
        Backbone.getServers().add(server);

        testNames();
        testLifecycle();
        testRestart();
        testDeletion();
        testRaces();
        testRandom();
    }

    private static void testNames() {
        for (String s : new String[]{"Good", "SixteenLetters16", "a-b_c", "[Wk]"}) check(Guilds.isValidName(s), s);
        for (String s : new String[]{"", "abc", "SeventeenLetters1", "a b c", "a%sb", "a*bc", "a/bc", "a\\bc", "a|bc", "a\"bc", "a?bc", "a<bc", "a>bc",
                "a:bc", "a.bc", "abc\n", "abc\u00e9"}) check(!Guilds.isValidName(s), "invalid: " + s);
        equal(50, Guild.getCapacity(101), "capacity");
        equal(100, Guild.getCapacity(255), "most members");
    }

    private static void testLifecycle() throws Exception {
        addPlayer("Alice", 60);
        addPlayer("Bob", 40);
        addPlayer("Carol", 20);
        addPlayer("Dave", 30);
        Client a = login(channel, "Alice"), b = login(channel, "Bob"), c = login(channel, "Carol"), d = login(channel, "Dave");
        check(!has(a.getReceived(), 225) && !has(a.getReceived(), 222), "nothing without guilds");

        // creation
        equal(0, a.result(named(201, "Heroes", 17), 201), "free name");
        equal(255, a.result(named(201, "He%s", 17), 201), "bad name");
        equal(1, a.result(create("Heroes", 0, Stone), 202), "no stone");
        PlayerGains.giveItem(a.player(), (short) Stone, 2);
        int slot = slotOfStone(a.player());
        equal(255, a.result(create("He%s", slot, Stone), 202), "creation with a bad name");
        equal(1, a.result(create("Heroes", slot + 2, Stone), 202), "wrong slot");
        equal(1, a.result(create("Heroes", 255, Stone), 202), "no such slot");
        equal(1, a.result(create("Heroes", slot, 1), 202), "another item");
        equal(2, PlayerGains.countItem(a.player(), (short) Stone), "stones after refusals");
        PlayerGains.giveItem(c.player(), (short) Stone, 1);
        equal(2, c.result(create("Heroes", slotOfStone(c.player()), Stone), 202), "level 20");
        clear(b);
        equal(0, a.result(create("Heroes", slot, Stone), 202), "created");
        equal(1, PlayerGains.countItem(a.player(), (short) Stone), "one stone used");
        equal(1, number("select count(*) from guilds where name = 'heroes'"), "stored, ignoring case");
        check(has(b.getReceived(), 228), "others see the name");
        equal("[5 60 1  1]", a.members.values().toString(), "only the master");
        equal(3, a.result(create("Heroes2", slot, Stone), 202), "second guild");
        equal(1, b.result(named(201, "HEROES", 17), 201), "name in use");
        PlayerGains.giveItem(d.player(), (short) Stone, 1);
        equal(255, d.result(create("HEROES", slotOfStone(d.player()), Stone), 202), "creation with a used name");
        equal(1, PlayerGains.countItem(d.player(), (short) Stone), "stone of a refused creation");
        sync(a, b, c, d);
        byte[] view = GamePacketCreator.getPlayerViewInfo(a.player()).array();
        equal(1 + 353, view.length - 2, "size of the player info");
        equal("Heroes", Client.string(view, 1 + 28, 17), "guild in the player info");

        // the database refuses it
        sql("insert into guilds (name, created) values ('Unknown', current_date)");
        equal(255, d.result(create("unknown", slotOfStone(d.player()), Stone), 202), "failed creation");
        equal(1, PlayerGains.countItem(d.player(), (short) Stone), "stone of a failed creation");
        check(d.guild.isEmpty() && Guilds.getName(d.player()).isEmpty(), "no guild");
        sql("delete from guilds where name = 'Unknown'");

        // invitations
        equal(3, a.result(invite("Nobody", "Heroes"), 206), "offline");
        equal(255, a.result(invite("Alice", "Heroes"), 206), "herself");
        check(a.send(invite("", "Heroes")).size() == 1, "empty name");
        check(b.send(invite("Carol", "Heroes")).isEmpty(), "invited by someone without a guild");
        check(has(b.send(answer(206, 0, "Alice")), 206) && b.guild.isEmpty(), "never invited");
        a.send(invite("Bob", "Heroes"));
        equal(2, a.result(invite("Bob", "Heroes"), 206), "invited twice");
        check(has(b.send(answer(206, 0, "Carol")), 206) && b.guild.isEmpty(), "invited by someone else");
        clear(a);
        b.send(answer(206, 1, "Alice"));
        byte[] refused = find(a.getReceived(), 206);
        equal(1, Client.u8(refused, 0), "refused");
        equal("Bob", Client.string(refused, 1, 20), "who refused");
        check(has(b.send(answer(206, 0, "Alice")), 206) && b.guild.isEmpty(), "accepted after refusing");
        join(a, b);
        equal(4, a.result(invite("Bob", "Heroes"), 206), "already a member");
        check(b.send(answer(206, 0, "Alice")).isEmpty(), "accepted twice");
        equal(255, b.result(invite("Carol", "Heroes"), 206), "invited by an initiate");
        join(a, c);
        join(a, d);
        sync(a, b, c, d);
        equal(4, a.members.size(), "four members");

        // grades
        equal(1, b.result(answer(216, 0, "Carol"), 216), "promoted by an initiate");
        for (int i = 1; i <= 4; i++) equal(0, a.result(answer(216, 0, "Bob"), 216), "promotion to " + i);
        equal(1, a.result(answer(216, 0, "Bob"), 216), "promotion to master");
        equal(1, a.result(answer(216, 1, "Alice"), 216), "demoting herself");
        equal(1, a.result(answer(216, 1, "Carol"), 216), "demoting an initiate");
        equal(1, a.result(answer(216, 0, "Nobody"), 216), "promoting a stranger");
        for (int i = 1; i <= 3; i++) equal(0, b.result(answer(216, 0, "Carol"), 216), "officer promotes to " + i);
        equal(1, b.result(answer(216, 0, "Carol"), 216), "to his own grade");
        equal(1, c.result(answer(216, 1, "Bob"), 216), "demoting a superior");
        equal(0, c.result(answer(216, 0, "Dave"), 216), "elite promotes");
        equal(0, c.result(answer(216, 1, "Dave"), 216), "elite demotes");
        sync(a, b, c, d);

        // titles
        equal(1, d.result(title("Dave", "Boss"), 208), "title by an initiate");
        equal(0, c.result(title("Dave", "Rookie"), 208), "title");
        equal(1, c.result(title("Dave", "a b"), 208), "title with a space");
        equal(1, c.result(title("Dave", "12345678901"), 208), "title without terminator");
        equal(0, a.result(title("Bob", "1234567890"), 208), "longest title");
        sync(a, b, c, d);
        equal(0, a.result(title("Bob", "    "), 208), "title removed");
        sync(a, b, c, d);

        // notice
        a.send(notice("Welcome to 100% Heroes"));
        equal("Welcome to 100% Heroes", d.notice, "notice");
        b.send(notice("Hacked"));
        a.send(notice("x".repeat(61)));
        a.send(notice(""));
        equal("Welcome to 100% Heroes", d.notice, "notice after refusals");
        a.send(notice("x".repeat(60)));
        sync(a, b, c, d);
        a.send(notice("Hello"));

        // chat
        clear(a, b, c, d);
        a.send(chat("Alice : hi", "Bob", "Carol"));
        byte[] text = find(b.getReceived(), 224);
        equal("Alice : hi", new String(text, 3, text.length - 3), "chat");
        check(has(c.getReceived(), 224) && !has(d.getReceived(), 224) && !has(a.getReceived(), 224), "receivers");
        clear(a, b, c, d);
        a.send(chat("Bob : I am a thief"));
        text = find(d.getReceived(), 224);
        equal("Alice : Bob : I am a thief", new String(text, 3, text.length - 3), "forged chat");
        a.send(chat("Alice : " + "y".repeat(200)));
        a.send(chat(""));
        sync(a, b, c, d);

        // info about members
        byte[] info = find(a.send(named(238, "Bob", 20)), 238);
        equal(0, Client.u8(info, 0), "channel");
        equal(1, Client.u8(info, 1), "job");
        equal(b.player().getMapId(), Client.u16(info, 3), "map");
        check(a.send(named(238, "Nobody", 20)).isEmpty(), "info about nobody");

        // level and job
        b.player().setLevel((short) 41);
        b.player().setJob2((byte) 5);
        Guilds.refresh();
        sync(a, b, c, d);
        check(a.members.get("Bob").startsWith("4 41 5"), "level and job");

        // maps
        equal(4, a.names.size(), "names on the map");
        int home = b.player().getMapId();
        check(MapTransfers.transfer(b.player(), home == 1 ? 2 : 1, null), "transfer");
        sync(a, b, c, d);
        check(b.names.containsKey(b.player().getId()) && !b.names.containsKey(a.player().getId()), "names on another map");
        MapTransfers.transfer(b.player(), home, null);
        sync(a, b, c, d);
        equal(4, b.names.size(), "names after returning");

        // mark
        equal(1, a.result(mark(512), 221), "mark");
        equal(0, a.result(mark(513), 221), "large mark");
        equal(0, a.result(mark(511), 221), "small mark");
        equal(0, a.result(mark(5000000), 221), "very large mark");
        equal(0, a.result(request(221), 221), "empty mark");
        equal(0, b.result(mark(512), 221), "mark by an officer");
        check(Guilds.getMark("heroes") != null, "stored mark");
        equal(1, number("select mark_version from guilds"), "mark version");

        // status
        clear(a);
        logout(d);
        byte[] status = find(a.getReceived(), 223);
        equal(1, Client.u8(status, 0), "logged out");
        equal("Dave", Client.string(status, 1, 20), "who logged out");
        d = login(otherChannel, "Dave");
        equal(0, Client.u8(find(a.getReceived().subList(a.getReceived().indexOf(status) + 1, a.getReceived().size()), 223), 0), "logged in");
        sync(a, b, c, d);
        equal(1, Client.u8(find(a.send(named(238, "Dave", 20)), 238), 0), "other channel");

        // transfer
        equal(255, b.result(named(218, "Alice", 20), 219), "offered by an officer");
        equal(3, a.result(named(218, "Dave", 20), 219), "other channel");
        equal(1, a.result(named(218, "Carol", 20), 219), "level 20");
        equal(255, a.result(named(218, "Alice", 20), 219), "to herself");
        check(has(b.send(answer(219, 0, "Alice")), 219), "never offered");
        clear(b);
        a.send(named(218, "Bob", 20));
        equal("Alice", Client.string(find(b.getReceived(), 218), 0, 20), "offer");
        clear(a);
        b.send(answer(219, 1, "Alice"));
        equal(2, Client.u8(find(a.getReceived(), 219), 0), "refused offer");
        a.send(named(218, "Bob", 20));
        clear(a);
        b.send(answer(219, 0, "Alice"));
        equal(0, Client.u8(find(a.getReceived(), 219), 0), "accepted offer");
        sync(a, b, c, d);
        check(b.members.get("Bob").startsWith("5") && b.members.get("Alice").startsWith("1"), "new master");

        // an offer or invitation ends when the sender leaves the game
        b.send(named(218, "Alice", 20));
        logout(b);
        check(has(a.send(answer(219, 0, "Bob")), 219), "answer to a master who left");
        b = login(channel, "Bob");
        check(b.members.get("Bob").startsWith("5"), "still the master");
        sync(a, b, c, d);

        // expel and leave
        equal(1, a.result(named(211, "Dave", 20), 211), "expelled by a member");
        equal(1, c.result(named(211, "Dave", 20), 211), "expelled by an elite");
        equal(1, b.result(named(211, "Bob", 20), 211), "expelling himself");
        clear(d, a);
        equal(0, b.result(named(211, "Dave", 20), 211), "expelled");
        equal(1, Client.u8(find(d.getReceived(), 212), 0), "expelled, not left");
        check(d.guild.isEmpty(), "no guild anymore");
        sync(a, b, c, d);
        equal(1, b.result(request(210), 210), "a master can't leave");
        clear(a);
        equal(0, c.result(request(210), 210), "left");
        equal(0, Client.u8(find(a.getReceived(), 212), 0), "left, not expelled");
        check(c.send(request(210)).isEmpty(), "left twice");
        check(!c.names.containsKey(c.player().getId()) && !a.names.containsKey(c.player().getId()), "name removed");
        sync(a, b, c, d);

        // expired
        Guilds.offerSeconds = 0;
        b.send(invite("Carol", "Heroes"));
        clear(c);
        b.send(invite("Carol", "Heroes"));
        check(has(c.getReceived(), 205), "invited again after the first one expired");
        check(has(c.send(answer(206, 0, "Bob")), 206) && c.guild.isEmpty(), "expired invitation");
        Guilds.offerSeconds = 60;

        // disconnected with an open invitation
        b.send(invite("Carol", "Heroes"));
        logout(c);
        c = login(channel, "Carol");
        check(has(c.send(answer(206, 0, "Bob")), 206) && c.guild.isEmpty(), "invitation of the previous session");

        // full
        b.player().setLevel((short) 4);
        Guilds.refresh();
        equal(5, b.result(invite("Carol", "Heroes"), 206), "full");
        b.player().setLevel((short) 41);
        Guilds.refresh();

        // disband
        equal(1, a.result(named(213, "Heroes", 17), 213), "disbanded by a member");
        equal(1, b.result(named(213, "Others", 17), 213), "another guild");
        equal(0, b.result(named(213, "Heroes", 17), 213), "disbanded");
        sync(a, b, c, d);
        equal(0, number("select count(*) from guilds") + number("select count(*) from guild_members"), "rows");
        check(a.names.isEmpty(), "no names left");
        equal(0, b.result(named(201, "Heroes", 17), 201), "the name is free again");

        // command
        equal("Created", command(b, "create", "Second"), "create command");
        equal("Joined", command(a, "join", "second"), "join command");
        sync(a, b, c, d);
        command(a, "leave");
        check(command(b).startsWith("Second, 1 of 20"), "info command: " + command(b));
        b.send(named(213, "Second", 17));

        // truncated requests change nothing
        for (int opcode : new int[]{201, 202, 205, 206, 208, 211, 213, 215, 216, 218, 219, 224, 238}) a.send(request(opcode));
        sync(a, b, c, d);
        for (Client x : new Client[]{a, b, c, d}) logout(x);
    }

    private static String command(Client c, String... args) throws Exception {
        String s = Commands.getCommands().get("guild").handler.run(c.player(), args);
        GuildSender.flush();
        return s;
    }

    private static void testRestart() throws Exception {
        Client a = login(channel, "Alice"), b = login(channel, "Bob"), c = login(channel, "Carol");
        command(a, "create", "Phoenix");
        join(a, b);
        a.send(answer(216, 0, "Bob"));
        a.send(title("Bob", "Friend"));
        a.send(notice("It's over"));
        a.send(mark(512));
        for (Client x : new Client[]{a, b, c}) logout(x);
        Guilds.unload();
        sql("update guilds set notice = 'Back'"); // proves that it was read again

        a = login(channel, "Alice");
        b = login(channel, "Bob");
        c = login(channel, "Carol");
        sync(a, b, c);
        equal("Phoenix", b.guild, "guild after a restart");
        equal("Back", b.notice, "notice after a restart");
        check(b.members.get("Bob").startsWith("1 41 5 Friend"), "member after a restart: " + b.members);
        check(Guilds.getMark("Phoenix") != null, "mark after a restart");

        // left without a master
        for (Client x : new Client[]{a, b, c}) logout(x);
        Guilds.unload();
        sql("delete from guild_members where grade = 5");
        sql("insert into guilds (name, created) values ('Empty', current_date)");
        b = login(channel, "Bob");
        check(b.members.get("Bob").startsWith("5"), "appointed master");
        equal(0, number("select count(*) from guilds where name = 'Empty'"), "empty guild");
        sync(b);
        b.send(named(213, "Phoenix", 17));
        logout(b);
    }

    private static void delete(String name) throws Exception {
        Client login = new Client();
        login.user = new User(login);
        login.user.setChannel(channel);
        login.user.login("acc" + name, "password");
        int position = 0;
        while (login.user.getPlayers()[position] == null) position++;
        PlayerDeleteRequest request = new PlayerDeleteRequest();
        request.setUser(login.user);
        EndianWriter w = new EndianWriter();
        w.write(position);
        w.writeAsciiString(name, 20);
        check(request.process(new EndianReader(w.array())), "deletion of " + name);
        GuildFeature.sendCharacterGuilds(login.user);
        byte[] guilds = find(login.getReceived(), 19);
        equal(1, Client.u8(guilds, 0), "characters with a guild");
        equal(1 + 18, guilds.length - 2, "size of 19");
        equal(position, Client.u8(guilds, 1), "slot");
        equal("Order", Client.string(guilds, 2, 17), "guild in the character selection");
        clear(login);
        request.run();
        equal(0, Client.u8(find(login.getReceived(), 19), 0), "no guild in the character selection");
        GuildSender.flush();
    }

    private static void testDeletion() throws Exception {
        for (String s : new String[]{"Erin", "Frank", "Grace"}) addPlayer(s, 50);
        Client a = login(channel, "Alice"), e = login(channel, "Erin"), f = login(channel, "Frank"), g = login(channel, "Grace");
        command(e, "create", "Order");
        join(e, a);
        join(e, f);
        join(e, g);
        e.send(answer(216, 0, "Alice"));
        logout(g);
        int id = idOf("Grace");
        delete("Grace");
        equal(0, number("select count(*) from guild_members where player_id = " + id), "deleted member");
        equal(3, a.members.size(), "members after a deletion");
        sync(a, e, f);

        logout(e);
        delete("Erin");
        check(a.members.get("Alice").startsWith("5"), "the highest grade succeeds");
        equal(2, a.members.size(), "members after deleting the master");
        sync(a, f);
        logout(a);
        logout(f);
        delete("Frank");
        delete("Alice");
        equal(0, number("select count(*) from guilds") + number("select count(*) from guild_members"), "nothing left");
        equal(false, Guilds.getMark("Order") != null, "forgotten");
    }

    private static void testRaces() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Client> clients = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                addPlayer("Racer" + i, 32);
                clients.add(login(channel, "Racer" + i));
                PlayerGains.giveItem(clients.get(i).player(), (short) Stone, 1);
            }
            for (int round = 0; round < 10; round++) {
                // the same name
                String name = "Race" + round;
                all(pool, clients, c -> c.send(create(name, slotOfStone(c.player()), Stone)));
                equal(1, number("select count(*) from guilds"), "one creator");
                Client master = clients.stream().filter(c -> !c.guild.isEmpty()).findFirst().orElseThrow(AssertionError::new);
                int stones = clients.stream().mapToInt(c -> PlayerGains.countItem(c.player(), (short) Stone)).sum();
                equal(7, stones, "stones");
                sync(clients.toArray(new Client[0]));

                // no more than the capacity: 4 members at level 8
                master.player().setLevel((short) 8);
                Guilds.refresh();
                for (Client c : clients) if (c != master) master.send(invite(c.player().getUsername(), name));
                all(pool, clients, c -> c.send(answer(206, 0, master.player().getUsername())));
                equal(4, number("select count(*) from guild_members"), "capacity");
                sync(clients.toArray(new Client[0]));

                // leaving, being expelled and the end of the guild
                all(pool, clients, c -> {
                    if (c != master) c.send(request(210));
                    else {
                        for (Client x : clients) c.send(named(211, x.player().getUsername(), 20));
                        c.send(named(213, name, 17));
                    }
                });
                sync(clients.toArray(new Client[0]));
                equal(0, number("select count(*) from guilds") + number("select count(*) from guild_members"), "disbanded");
                master.player().setLevel((short) 32);
                PlayerGains.giveItem(master.player(), (short) Stone, 1);
            }
            for (Client c : clients) logout(c);
        } finally {
            pool.shutdown();
        }
    }

    private interface Action {
        void run(Client c) throws Exception;
    }

    private static void all(ExecutorService pool, List<Client> clients, Action action) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (Client c : clients) {
            futures.add(pool.submit(() -> {
                start.await();
                action.run(c);
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) f.get();
    }

    /**
     * Everyone does anything at the same time, including changing maps and disconnecting
     */
    private static void testRandom() throws Exception {
        int count = 6;
        Client[] clients = new Client[count];
        for (int i = 0; i < count; i++) clients[i] = login(channel, "Racer" + i);
        ExecutorService pool = Executors.newFixedThreadPool(count);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                Random random = new Random(index);
                for (int n = 0; n < 400; n++) {
                    Client c = clients[index];
                    String name = "Racer" + random.nextInt(count);
                    switch (random.nextInt(14)) {
                        case 0: Commands.getCommands().get("guild").handler.run(c.player(), new String[]{"create", "Rand" + random.nextInt(3)}); break;
                        case 1: case 2: case 3: c.send(invite(name, "")); break;
                        case 4: case 5: case 6: c.send(answer(206, random.nextInt(4) == 0 ? 1 : 0, name)); break;
                        case 7: c.send(answer(216, random.nextInt(3) == 0 ? 1 : 0, name)); break;
                        case 8: c.send(named(218, name, 20)); break;
                        case 9: c.send(answer(219, 0, name)); break;
                        case 10: c.send(title(name, "T" + random.nextInt(100))); break;
                        case 11: if (random.nextInt(4) == 0) c.send(random.nextBoolean() ? request(210) : named(211, name, 20)); break;
                        case 12: MapTransfers.transfer(c.player(), 1 + random.nextInt(2), null); break;
                        case 13:
                            if (random.nextInt(4) != 0) break;
                            c.handler.sessionClosed(c);
                            check(c.error == null, "" + c.error);
                            clients[index] = login(channel, "Racer" + index);
                            break;
                    }
                }
                return null;
            }));
        }
        for (Future<?> f : futures) f.get();
        pool.shutdown();
        for (Client c : clients) MapTransfers.transfer(c.player(), 1, null);
        sync(clients);
        equal(number("select count(*) from guilds"), number("select count(*) from guild_members where grade = 5"), "one master each");
        equal(0, number("select count(*) from guilds where id not in (select guild_id from guild_members)"), "no empty guilds");
        System.out.println(number("select count(*) from guilds") + " guilds and " + number("select count(*) from guild_members") + " members after the random test");
    }
}
