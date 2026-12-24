package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.friends.GameOptions;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.cashshop.CashShop;
import com.izarooni.wkem.feature.combat.Combat;
import com.izarooni.wkem.feature.inventory.EquipRules;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.feature.quests.QuestFactory;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.scheduler.TaskExecutor;
import com.izarooni.wkem.server.Server;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.service.Backbone;
import com.izarooni.wkem.util.Trunk;
import org.apache.mina.core.future.DefaultWriteFuture;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;
import org.h2.jdbcx.JdbcConnectionPool;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Plain main, there is no test library. Run from the project directory, needs the value folder; uses an in-memory
 * database and a socket on a free port.
 */
public class TradeTest {

    private static final int StartMap = 301;
    private static JdbcConnectionPool pool;
    private static Channel channel, otherChannel;
    private static Map map;
    private static short sword, potion, bound;
    private static int checks;

    /**
     * What the client makes of the packets, read with the offsets it uses
     */
    private static class Client extends DummySession {
        final int id;
        volatile boolean asked, open, partnerConfirmed;
        volatile int askedBy;
        int partner, zed, partnerZed, money = -1;
        int cancelled, completed, refused, full, lastResult = -1;
        final short[] own = new short[8], theirs = new short[8];
        final short[] ownQuantity = new short[8], theirQuantity = new short[8];
        final byte[][] theirStats = new byte[8][];
        final List<String> messages = new ArrayList<>(), talk = new ArrayList<>();
        int invited = -1;
        final TreeMap<Integer, Integer> bags = new TreeMap<>(); // tab * 1000 + slot -> id | quantity << 16

        Client(int id) {
            this.id = id;
        }

        @Override
        public synchronized WriteFuture write(Object message) {
            byte[] packet = ((EndianWriter) message).array();
            ByteBuffer b = ByteBuffer.wrap(packet, 2, packet.length - 2).slice().order(ByteOrder.LITTLE_ENDIAN);
            switch (packet[0] & 0xFF | (packet[1] & 0xFF) << 8) {
                case 79: // [004C45A0]
                    lastResult = b.get(0);
                    if (b.get(0) == 0) {
                        size(b, 5);
                        askedBy = b.getShort(1);
                        asked = true; // last, other threads read it
                        if (b.getShort(3) != id) throw new AssertionError("asked for " + b.getShort(3));
                    } else if (b.get(0) == 1) {
                        size(b, 6);
                        if (channel.getPlayers().get(id).getMap().getPlayers().get((int) b.getShort(4)) == null) throw new AssertionError("the client would crash");
                        if (b.get(1) == 0) open(b.getShort(4));
                        else refused++;
                    } else {
                        size(b, 1);
                    }
                    break;
                case 80: // [004C4860]
                    if (b.get(0) == 1) {
                        size(b, 1);
                        full++;
                    } else if (b.get(3) < 8) {
                        size(b, 21);
                        boolean mine = b.getShort(1) == id;
                        (mine ? own : theirs)[b.get(3)] = b.getShort(6);
                        (mine ? ownQuantity : theirQuantity)[b.get(3)] = b.getShort(8);
                        if (!mine) theirStats[b.get(3)] = Arrays.copyOfRange(packet, 12, 23);
                    } else {
                        size(b, 8);
                        if (b.getShort(1) == id) zed = b.getInt(4);
                        else partnerZed = b.getInt(4);
                    }
                    break;
                case 81: // [004C4940]
                    size(b, 1);
                    partnerConfirmed = b.get(0) == 0;
                    break;
                case 82: // [004C4960]
                    if (b.get(0) == 0) {
                        size(b, 7 + 300 * (b.get(1) + b.get(2)));
                        bags.clear();
                        int at = 3;
                        for (int tab = 0; tab < 2; tab++) {
                            for (int bag = 0; bag < b.get(1 + tab); bag++, at += 300) {
                                for (int i = 0; i < 20; i++) {
                                    if (b.getShort(at + i * 2) == 0) continue;
                                    bags.put(tab * 1000 + bag * 20 + i, b.getShort(at + i * 2) | b.getShort(at + 40 + i * 2) << 16);
                                }
                            }
                        }
                        money = b.getInt(at);
                        completed++;
                    } else {
                        size(b, 1);
                        cancelled++;
                    }
                    clear();
                    break;
                case 127: // party invitation
                    invited = b.get(1);
                    break;
                case 172: // [004C7710]
                    talk.add(b.get(0) == 0 ? new String(packet, 24, packet.length - 25) : "failed " + b.get(0));
                    break;
                case 61:
                    messages.add(new String(packet, 5, packet.length - 5));
                    break;
            }
            return new DefaultWriteFuture(this);
        }

        private static void size(ByteBuffer b, int size) {
            if (b.limit() != size) throw new AssertionError("size " + b.limit() + ", expected " + size);
        }

        void open(int partner) {
            clear();
            this.partner = partner;
            open = true;
        }

        private void clear() {
            asked = open = partnerConfirmed = false;
            zed = partnerZed = 0;
            Arrays.fill(own, (short) 0);
            Arrays.fill(theirs, (short) 0);
        }

        synchronized void reset() {
            clear();
            cancelled = completed = refused = full = 0;
            lastResult = money = -1;
            messages.clear();
            bags.clear();
        }
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static Client client(Player p) {
        return (Client) p.getUser().getSession();
    }

    /**
     * @param values pairs of size and value
     */
    private static void send(Player player, int opcode, int... values) {
        ByteBuffer b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < values.length; i += 2) {
            if (values[i] == 1) b.put((byte) values[i + 1]);
            else if (values[i] == 2) b.putShort((short) values[i + 1]);
            else b.putInt(values[i + 1]);
        }
        try {
            PacketRequest request = PacketOperations.handlerOf(opcode).getDeclaredConstructor().newInstance();
            request.setUser(player.getUser());
            if (request.process(new EndianReader(Arrays.copyOf(b.array(), b.position())))) request.run();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void ask(Player from, Player to) {
        send(from, 79, 1, 0, 2, from.getId(), 2, to.getId());
    }

    private static void answer(Player to, Player from, boolean accept) {
        if (accept) client(to).open(from.getId()); // before the packet is sent [00523950]
        send(to, 79, 1, 1, 1, accept ? 0 : 1, 2, from.getId(), 2, to.getId());
    }

    private static void offer(Player p, int slot, int tab, int inventorySlot, int item, int quantity) {
        send(p, 80, 2, p.getId(), 1, slot, 1, tab, 1, inventorySlot, 2, item, 2, quantity, 4, 0, 4, 0, 2, 0, 1, 0);
    }

    private static void zed(Player p, int zed) {
        send(p, 80, 2, p.getId(), 1, 8, 4, zed);
    }

    private static void confirm(Player p) {
        send(p, 81, 1, 0);
    }

    private static void close(Player p) {
        send(p, 81, 1, 1);
    }

    private static void start(Player a, Player b) {
        client(a).reset();
        client(b).reset();
        ask(a, b);
        check(client(b).asked && client(b).askedBy == a.getId(), "asked");
        answer(b, a, true);
        check(client(a).open && client(a).partner == b.getId(), "opened");
    }

    private static Storage equip(Player p) {
        return p.getStorage().get(StorageType.Equip);
    }

    private static Storage items(Player p) {
        return p.getStorage().get(StorageType.Item);
    }

    private static void put(Storage storage, int slot, Item item) {
        synchronized (PlayerGains.class) {
            if (storage.getItem(slot) != null) storage.removeItem(storage.getItem(slot));
            if (item != null) storage.putItem((byte) slot, item);
        }
    }

    private static void clear(Player p) {
        for (int i = 0; i < 100; i++) {
            put(equip(p), i, null);
            put(items(p), i, null);
        }
    }

    private static Item rare() {
        Item item = new Item(sword);
        item.getStats().setLevel((byte) 7);
        item.getStats().setRarity((byte) 10);
        for (int i = 0; i < 3; i++) {
            item.getStats().setAddOption(i, (byte) (i + 1));
            item.getStats().setOption(i, (short) (300 + i));
        }
        return item;
    }

    private static int count(Player p, short id) {
        return equip(p).findItem(i -> i.getId() == id).mapToInt(Item::getQuantity).sum()
                + items(p).findItem(i -> i.getId() == id).mapToInt(Item::getQuantity).sum();
    }

    private static Player load(int id) throws SQLException {
        Player player = new Player();
        try (Connection con = pool.getConnection(); PreparedStatement ps = con.prepareStatement("select * from players where id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                player.load(con, rs);
            }
        }
        return player;
    }

    private static Player enter(int id) throws SQLException {
        Player player = load(id);
        player.setMapId(StartMap);
        player.setHp(player.getMaxHp());
        User user = new User(new Client(id));
        user.setId(id);
        user.setUsername("u" + id);
        user.setChannel(channel);
        user.setPlayer(player);
        player.setUser(user);
        channel.getPlayers().put(id, player);
        map.addEntity(player);
        Features.onGameEnter(player);
        return player;
    }

    private static long sql(String sql) throws SQLException {
        try (Connection con = pool.getConnection(); Statement st = con.createStatement()) {
            if (!st.execute(sql)) return st.getUpdateCount();
            try (ResultSet rs = st.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public static void main(String[] args) {
        try {
            run();
            System.out.println("OK, " + checks + " checks");
            System.exit(0);
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        }
    }

    private static void run() throws Exception {
        pool = JdbcConnectionPool.create("jdbc:h2:mem:trade;DB_CLOSE_DELAY=-1", "root", "");
        pool.setMaxConnections(30);
        Field f = Trunk.class.getDeclaredField("pool");
        f.setAccessible(true);
        f.set(null, pool);
        com.izarooni.wkem.io.Config.load(null);
        DataReader.createCache();
        try (Connection con = Trunk.getConnection()) {
            Trunk.migrate(con);
        }
        Features.init();
        for (int op = 79; op <= 81; op++) check(PacketOperations.handlerOf(op) != null, "handler of " + op);

        channel = new Channel(0, 0, "127.0.0.1", 0, 10); // any free port
        otherChannel = new Channel(0, 1, "127.0.0.1", 0, 10);
        Server server = new Server(0);
        server.getChannels().addAll(List.of(channel, otherChannel));
        Backbone.getServers().add(server);
        map = channel.getMap(StartMap);

        Player dummy = new Player();
        dummy.setLevel((short) 200);
        for (int id = 1; id < 6500; id++) {
            if (ItemFactory.getBaseItem((short) id) == null) continue;
            Item item = new Item((short) id);
            boolean free = TradeRules.getRefusal(item) == null;
            if (free && sword == 0 && item.getStorageType() == StorageType.Equip && EquipRules.canEquip(dummy, item.getTemplate(), new Storage(StorageType.Equipped, (short) 100, (byte) 1))) sword = (short) id;
            if (free && potion == 0 && item.getStorageType() == StorageType.Item && item.getMaxStack() == 100) potion = (short) id;
            if (!free && bound == 0 && item.getStorageType() == StorageType.Item && !item.getTemplate().untradeable) bound = (short) id;
        }
        check(sword != 0 && potion != 0 && bound != 0, "test items");
        System.out.println("sword " + sword + ", potion " + potion + ", bound " + bound);

        for (int i = 1; i <= 12; i++) {
            sql("insert into users values (" + i + ", 'u" + i + "', 'p')");
            sql("insert into players (account_id, id, username, hair, eyes, gender, money) values (" + i + ", " + i + ", 'p" + i + "', 1, 1, 1, 1000)");
        }
        Player a = enter(1), b = enter(2), c = enter(3);

        requests(a, b, c);
        options(a, b, c);
        complete(a, b);
        offers(a, b);
        space(a, b);
        changed(a, b);
        failedSave(a, b);
        leaving(a, b, c);
        races();
        chaos();
        channel.dispose();
        otherChannel.dispose();
        TaskExecutor.dispose();
    }

    /** the check boxes of the option window */
    private static void refuse(Player p, int... options) {
        int[] values = new int[20];
        for (int i = 0; i < 10; i++) values[i * 2] = 1;
        for (int o : options) values[o * 2 + 1] = 1;
        send(p, 74, values);
    }

    /** in the chat of the trade window */
    private static void talk(Player from, Player to) {
        ByteBuffer name = ByteBuffer.wrap(Arrays.copyOf(to.getUsername().getBytes(), 20)).order(ByteOrder.LITTLE_ENDIAN);
        send(from, 172, 1, 0, 4, name.getInt(), 4, name.getInt(), 4, name.getInt(), 4, name.getInt(), 4, name.getInt(), 1, 2, 1, 'h', 1, 'i', 1, 10);
    }

    private static void options(Player a, Player b, Player c) {
        refuse(b, GameOptions.RefuseTrade);
        client(b).reset();
        ask(a, b);
        check(client(a).lastResult == 2 && !client(b).asked, "refuses to trade");
        send(a, 126, 1, 0, 2, b.getId(), 4, 0, 4, 0, 4, 0, 4, 0, 4, 0, 1, 0, 1, 0);
        check(client(a).invited == -1, "only refuses to trade");
        send(b, 127, 1, 1, 1, 2, 2, a.getId(), 4, 0, 4, 0, 4, 0, 4, 0, 4, 0, 1, 0, 1, 0);
        check(client(a).invited == 2, "invitation was shown and refused");
        refuse(b, GameOptions.RefuseParty, GameOptions.RefuseWhispers);
        client(a).invited = -1;
        send(a, 126, 1, 0, 2, b.getId(), 4, 0, 4, 0, 4, 0, 4, 0, 4, 0, 1, 0, 1, 0);
        check(client(a).invited == 1, "refuses parties");

        talk(a, b);
        check(client(a).talk.isEmpty() && client(b).talk.isEmpty(), "chat without a trade");
        start(a, b);
        talk(a, b);
        check(client(a).talk.equals(List.of("hi")) && client(b).talk.equals(List.of("hi")), "chat in the trade window while whispers are refused");
        talk(c, b);
        check(client(c).talk.isEmpty() && client(b).talk.size() == 1, "chat of someone else");
        close(a);
        talk(a, b);
        check(client(b).talk.size() == 1, "chat after the trade");
        refuse(b);
        client(a).reset();
        client(b).reset();
    }

    private static void requests(Player a, Player b, Player c) throws Exception {
        ask(a, a);
        check(client(a).lastResult == 3, "asked themselves");
        send(a, 79, 1, 0, 2, a.getId(), 2, 3999);
        check(client(a).lastResult == 3, "not in the map");
        send(a, 79, 1, 0, 2, c.getId(), 2, b.getId());
        check(!client(b).asked, "asked in the name of someone else");

        ask(a, b);
        check(client(b).asked, "asked");
        ask(c, b);
        check(client(c).lastResult == 4, "b has been asked already");
        ask(c, a);
        check(client(c).lastResult == 4, "a is waiting for an answer");
        answer(b, a, false);
        check(client(a).refused == 1 && !client(a).open, "refused");
        answer(b, a, true);
        check(!client(a).open && client(b).cancelled == 1 && !client(b).open, "accepted after refusing");
        answer(b, a, false);
        check(client(a).refused == 1, "refused twice");
        answer(b, c, true);
        check(!client(c).open, "accepted without a request");

        ask(a, b);
        send(b, 79, 1, 1, 1, 0, 2, a.getId(), 2, c.getId());
        send(c, 79, 1, 1, 1, 0, 2, a.getId(), 2, c.getId());
        send(a, 79, 1, 1, 1, 0, 2, a.getId(), 2, a.getId());
        check(!client(a).open, "accepted by someone else");
        ask(a, c); // the dialog of b is gone by now
        answer(b, a, true);
        check(!client(a).open, "accepted a replaced request");
        answer(c, a, true);
        check(client(a).open && client(c).open, "opened");
        ask(b, a);
        check(client(b).lastResult == 4, "a is trading");
        ask(b, c);
        check(client(b).lastResult == 4, "c is trading");
        // opened an npc shop, which closes the window without telling the server
        client(c).reset();
        ask(a, b);
        check(client(c).cancelled == 1 && client(b).asked, "a new request ends the old trade");
        answer(b, a, false);

        Trades.setRefusing(b, true);
        ask(a, b);
        check(client(a).lastResult == 2, "refusing");
        Trades.setRefusing(b, false);
        b.setHp(0);
        ask(a, b);
        check(client(a).lastResult == 2, "dead");
        b.setHp(b.getMaxHp());

        Trades.requestTimeout = 30;
        client(a).reset();
        ask(a, b);
        Thread.sleep(60);
        answer(b, a, true);
        check(!client(a).open && !client(b).open, "accepted too late");
        ask(a, b);
        Thread.sleep(60);
        ask(c, b);
        check(client(b).askedBy == c.getId(), "an expired request blocks b");
        answer(b, c, false);
        Trades.requestTimeout = 10_000;

        // nothing without a trade
        client(a).reset();
        offer(a, 0, 1, 0, potion, 1);
        zed(a, 5);
        confirm(a);
        check(client(a).cancelled == 3, "no trade");
        close(a);
        check(client(a).cancelled == 3 && Trades.describe(a).equals("no trade"), "closed nothing");
        // malformed
        send(a, 79);
        send(a, 79, 1, 1, 2, 1, 2, 2);
        send(a, 79, 1, 7, 4, 0);
        send(a, 80, 2, a.getId(), 1, 0, 4, 0);
        send(a, 81);
    }

    private static void complete(Player a, Player b) throws Exception {
        clear(a);
        clear(b);
        put(equip(a), 3, rare());
        put(items(a), 0, new Item(potion, 30));
        put(items(b), 5, new Item(potion, 80));
        Item kept = new Item(sword);
        put(equip(b), 0, kept);
        start(a, b);
        offer(a, 2, 0, 3, sword, 1);
        check(client(b).theirs[2] == sword && client(a).own[2] == sword, "item shown to both");
        EndianWriter w = new EndianWriter();
        rare().getStats().encode(w);
        check(Arrays.equals(client(b).theirStats[2], w.array()), "stats shown");
        offer(a, 0, 1, 0, potion, 25);
        check(client(b).theirs[0] == potion && client(b).theirQuantity[0] == 25, "quantity shown");
        zed(b, 400);
        check(client(a).partnerZed == 400 && client(b).zed == 400, "money shown");
        confirm(a);
        check(client(b).partnerConfirmed && !client(a).partnerConfirmed, "confirmation shown");
        check(client(a).completed == 0, "completed by one");
        offer(b, 0, 1, 5, potion, 1);
        zed(a, 1);
        check(client(a).theirs[0] == 0 && client(a).zed == 0 && client(b).messages.size() == 1, "changed after a confirmation");
        confirm(a);
        check(client(a).completed == 0, "confirmed twice");
        confirm(b);
        check(client(a).completed == 1 && client(b).completed == 1 && client(a).cancelled + client(b).cancelled == 0, "completed");
        close(a); // the client always does
        close(b);

        check(a.getZed() == 1400 && b.getZed() == 600 && client(a).money == 1400 && client(b).money == 600, "money");
        check(equip(a).getItems().isEmpty() && count(a, potion) == 5, "given by a");
        check(count(b, potion) == 105 && items(b).getItem(5).getQuantity() == 100 && items(b).getItem(0).getQuantity() == 5, "stacked");
        check(equip(b).getItem(0) == kept && TradeOffer.sameStats(equip(b).getItem(1), rare()), "stats kept");
        check(client(a).bags.size() == 1 && client(a).bags.get(1000) == (potion | 5 << 16), "bags of a");
        check(client(b).bags.equals(new TreeMap<>(java.util.Map.of(0, sword | 1 << 16, 1, sword | 1 << 16, 1005, potion | 100 << 16, 1000, potion | 5 << 16))), "bags of b");

        // both are in the database although neither has been saved
        Player savedA = load(1), savedB = load(2);
        check(savedA.getZed() == 1400 && savedB.getZed() == 600, "money saved");
        check(count(savedA, potion) == 5 && count(savedB, potion) == 105 && count(savedB, sword) == 2 && count(savedA, sword) == 0, "items saved");
        check(TradeOffer.sameStats(equip(savedB).getItem(1), rare()), "stats saved");
    }

    private static void offers(Player a, Player b) {
        clear(a);
        clear(b);
        a.setZed(20_000_000);
        b.setZed(100);
        put(equip(a), 0, new Item(sword));
        put(items(a), 0, new Item(potion, 50));
        put(items(a), 1, new Item(bound, 1));
        Item gacha = new Item(sword);
        gacha.getStats().setRarity((byte) 11);
        put(equip(a), 1, gacha);
        Item broken = new Item(sword);
        broken.getStats().setRarity((byte) -1);
        put(equip(a), 2, broken);
        put(equip(a), 4, new Item((short) 1458));
        int delivery = QuestFactory.getQuests().stream().mapToInt(q -> q.deliverItem)
                .filter(i -> i != 0 && ItemFactory.getBaseItem((short) i) != null).findFirst().orElseThrow();
        put(items(a), 2, new Item((short) delivery));

        start(a, b);
        int[][] bad = {{0, 0, 0, potion, 1}, {0, 0, 5, sword, 1}, {0, 0, 200, sword, 1}, {0, 0, 0, sword, 0}, {0, 0, 0, sword, 2},
                {0, 1, 0, potion, 51}, {0, 1, 0, potion, 65535}, {0, 2, 0, sword, 1}, {0, 255, 0, sword, 1}, {9, 0, 0, sword, 1}, {255, 0, 0, sword, 1}};
        for (int[] o : bad) offer(a, o[0], o[1], o[2], o[3], o[4]);
        check(client(a).messages.isEmpty(), "messages");
        int[][] refused = {{0, 0, 1, sword, 1}, {0, 0, 2, sword, 1}, {0, 0, 4, 1458, 1}, {0, 1, 1, bound, 1}, {0, 1, 2, delivery, 1}};
        for (int i = 0; i < refused.length; i++) {
            offer(a, refused[i][0], refused[i][1], refused[i][2], refused[i][3], refused[i][4]);
            check(client(a).messages.size() == i + 1, "told about " + refused[i][3]);
        }
        check(client(b).theirs[0] == 0 && client(a).own[0] == 0, "bad offer accepted");
        send(a, 80, 2, b.getId(), 1, 0, 1, 0, 1, 0, 2, sword, 2, 1, 4, 0, 4, 0, 2, 0, 1, 0);
        check(client(b).theirs[0] == 0, "offered for someone else");

        offer(a, 0, 1, 0, potion, 20);
        offer(a, 1, 1, 0, potion, 20);
        check(client(b).theirs[0] == potion && client(b).theirs[1] == 0, "same slot twice");
        offer(a, 0, 0, 0, sword, 1);
        check(client(b).theirs[0] == potion, "replaced an offer");

        for (int z : new int[]{0, -1, Integer.MIN_VALUE, 10_000_001, Integer.MAX_VALUE}) zed(a, z);
        zed(b, 101);
        check(client(b).partnerZed == 0 && client(a).partnerZed == 0, "bad money accepted");
        b.setZed(Integer.MAX_VALUE - 5);
        zed(a, 6);
        check(client(b).partnerZed == 0 && client(a).messages.size() == refused.length + 1, "too much money for b");
        zed(a, 5);
        zed(a, 4);
        check(client(b).partnerZed == 5, "money twice");
        // b has found some money since
        check(PlayerGains.gainZed(b, 1), "gain");
        confirm(a);
        confirm(b);
        check(client(a).cancelled == 1 && client(b).cancelled == 1 && a.getZed() == 20_000_000 && count(b, potion) == 0, "money overflow");
        // every item the client marks as untradeable, not just those that can't be sold
        check(TradeRules.getRefusal(new Item((short) 305)) == null, "arrows can't be sold but traded");
        a.setZed(1000);
        b.setZed(1000);
    }

    private static void space(Player a, Player b) {
        clear(a);
        clear(b);
        for (int i = 0; i < 20; i++) {
            put(equip(a), i, new Item(sword));
            put(equip(b), i, i == 19 ? rare() : new Item(sword));
        }
        start(a, b);
        offer(a, 0, 0, 0, sword, 1);
        check(client(a).full == 1 && client(b).theirs[0] == 0, "b is full");
        close(b);

        // a stack that fits only partially
        for (int i = 0; i < 20; i++) put(items(b), i, new Item(potion, i == 7 ? 90 : 100));
        put(items(a), 0, new Item(potion, 100));
        start(a, b);
        offer(a, 0, 1, 0, potion, 11);
        check(client(a).full == 1, "11 don't fit");
        offer(a, 0, 1, 0, potion, 10);
        check(client(b).theirs[0] == potion, "10 fit");
        // b makes room and fills it again
        PlayerGains.giveItem(b, potion, 1);
        confirm(a);
        confirm(b);
        check(client(a).cancelled == 1 && client(b).cancelled == 1 && count(a, potion) == 100 && count(b, potion) == 1991, "full at the end");

        // full inventories can swap once one of them has made room
        put(equip(a), 0, null);
        start(a, b);
        offer(b, 0, 0, 19, sword, 1);
        put(equip(a), 0, new Item(sword));
        offer(a, 0, 0, 5, sword, 1);
        confirm(b);
        confirm(a);
        check(client(a).completed == 1 && equip(a).getItems().size() == 20 && equip(b).getItems().size() == 20, "swapped");
        check(TradeOffer.sameStats(equip(a).getItem(5), rare()) && equip(b).getItem(19).getStats().isPlain(), "stats swapped");
    }

    /**
     * Everything a player can do to an item that is in a trade
     */
    private static void changed(Player a, Player b) {
        List<Runnable> changes = List.of(
                () -> send(a, 56, 1, 1, 1, 0, 2, potion, 2, 45, 1, 0), // drop
                () -> send(a, 53, 1, 1, 1, 0, 2, potion, 1, 1, 1, 9), // move
                () -> send(a, 234, 1, 1, 1, 0, 2, potion), // destroy
                () -> PlayerGains.takeItem(a, potion, 45),
                () -> PlayerGains.gainZed(a, -1),
                () -> send(a, 54, 1, 0, 1, 4, 2, sword, 1, 0, 1, (int) ItemFactory.getBaseItem(sword).slotNo), // equip
                () -> equip(a).getItem(4).getStats().setLevel((byte) 1), // enchanting
                () -> { // replaced with a worse one
                    put(equip(a), 4, new Item(sword));
                });
        for (int i = 0; i < changes.size(); i++) {
            for (int when = 0; when < 3; when++) { // before a confirmation, after one's own, after the other one's
                clear(a);
                clear(b);
                for (StorageType t : new StorageType[]{StorageType.Equipped}) a.getStorage().get(t).getItems().forEach(a.getStorage().get(t)::removeItem);
                a.setLevel((short) 200);
                a.setZed(1000);
                b.setZed(1000);
                put(items(a), 0, new Item(potion, 50));
                put(equip(a), 4, rare());
                start(a, b);
                offer(a, 0, 1, 0, potion, 10);
                offer(a, 1, 0, 4, sword, 1);
                zed(a, 1000);
                check(client(b).theirs[0] == potion && client(b).theirs[1] == sword && client(b).partnerZed == 1000, "offered");
                if (when == 1) confirm(a);
                if (when == 2) confirm(b);
                changes.get(i).run();
                int potions = count(a, potion), swords = count(a, sword), money = a.getZed();
                boolean intact = items(a).getItem(0) != null && items(a).getItem(0).getId() == potion && items(a).getItem(0).getQuantity() >= 10
                        && equip(a).getItem(4) != null && TradeOffer.sameStats(equip(a).getItem(4), rare()) && money == 1000;
                check(!intact, "change " + i + " did nothing");
                if (when != 1) confirm(a);
                if (when != 2) confirm(b);
                check(client(a).cancelled == 1 && client(b).cancelled == 1, "change " + i + " at " + when + ": cancelled "
                        + client(a).cancelled + " " + client(b).cancelled + ", completed " + client(a).completed);
                check(count(b, potion) == 0 && count(b, sword) == 0 && b.getZed() == 1000, "b got something");
                check(count(a, potion) == potions && count(a, sword) == swords && a.getZed() == money, "a lost something");
            }
        }
        a.setLevel((short) 1);
        // using a part of what isn't offered is fine
        clear(a);
        clear(b);
        a.setZed(1000);
        put(items(a), 0, new Item(potion, 50));
        start(a, b);
        offer(a, 0, 1, 0, potion, 10);
        PlayerGains.takeItem(a, potion, 40);
        confirm(a);
        confirm(b);
        check(client(a).completed == 1 && count(a, potion) == 0 && count(b, potion) == 10, "the rest of the stack");
    }

    private static Connection failing(Connection con, String at, int after) {
        AtomicInteger left = new AtomicInteger(after);
        return (Connection) Proxy.newProxyInstance(TradeTest.class.getClassLoader(), new Class[]{Connection.class}, (proxy, method, args) -> {
            if (method.getName().equals(at) && left.getAndDecrement() == 0) {
                if (at.equals("close")) con.close();
                throw new SQLException("test");
            }
            try {
                return method.invoke(con, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    private static void failedSave(Player a, Player b) throws Exception {
        clear(a);
        clear(b);
        a.setZed(1000);
        b.setZed(1000);
        put(equip(a), 0, rare());
        put(items(b), 0, new Item(potion, 50));
        try (Connection con = pool.getConnection()) {
            a.save(con);
            b.save(con);
        }
        // counts the statements of a trade so that every one of them can fail
        AtomicInteger statements = new AtomicInteger();
        Trades.connections = () -> {
            Connection con = Trunk.getConnection();
            return (Connection) Proxy.newProxyInstance(TradeTest.class.getClassLoader(), new Class[]{Connection.class}, (proxy, method, args) -> {
                if (method.getName().equals("prepareStatement")) statements.incrementAndGet();
                if (method.getName().equals("commit")) throw new SQLException("test");
                return method.invoke(con, args);
            });
        };
        failTrade(a, b);
        check(statements.get() > 4, "statements");
        System.out.println(statements + " statements to save a trade, errors with 'test' are expected");
        for (int i = 0; i < statements.get(); i++) {
            int n = i;
            Trades.connections = () -> failing(Trunk.getConnection(), "prepareStatement", n);
            failTrade(a, b);
        }
        Trades.connections = () -> {
            throw new SQLException("test");
        };
        failTrade(a, b);
        Trades.connections = () -> failing(Trunk.getConnection(), "close", 0);
        trade(a, b);
        check(client(a).completed == 1 && count(load(1), potion) == 50 && count(load(2), sword) == 1, "saved although closing failed");
        Trades.connections = Trunk::getConnection;

        // everyone else has the connections and waits for PlayerGains.class, like after many disconnects at once
        clear(a);
        clear(b);
        b.setZed(1000);
        put(equip(a), 0, rare());
        put(items(b), 0, new Item(potion, 50));
        List<Connection> all = new ArrayList<>();
        for (int i = 0; i < 30; i++) all.add(pool.getConnection());
        long start = System.nanoTime();
        together(() -> trade(a, b), () -> {
            try {
                Thread.sleep(300);
                synchronized (PlayerGains.class) {
                    for (Connection con : all) con.close();
                }
            } catch (SQLException | InterruptedException e) {
                throw new RuntimeException(e);
            }
        });
        check(client(a).completed == 1 && System.nanoTime() - start < 5_000_000_000L, "waited for a connection");
    }

    private static void trade(Player a, Player b) {
        start(a, b);
        offer(a, 0, 0, 0, sword, 1);
        offer(b, 0, 1, 0, potion, 50);
        zed(b, 300);
        confirm(a);
        confirm(b);
    }

    private static void failTrade(Player a, Player b) throws SQLException {
        trade(a, b);
        check(client(a).cancelled == 1 && client(b).cancelled == 1 && client(a).completed == 0, "completed without saving");
        for (Player p : new Player[]{a, load(1)}) {
            check(p.getZed() == 1000 && count(p, sword) == 1 && count(p, potion) == 0 && TradeOffer.sameStats(equip(p).getItem(0), rare()), "a is unchanged");
        }
        for (Player p : new Player[]{b, load(2)}) {
            check(p.getZed() == 1000 && count(p, sword) == 0 && count(p, potion) == 50, "b is unchanged");
        }
    }

    private interface Leave {
        void run(Player p) throws Exception;
    }

    private static void leaving(Player a, Player b, Player c) throws Exception {
        TreeMap<String, Leave> ways = new TreeMap<>();
        ways.put("close", TradeTest::close);
        ways.put("death", p -> Combat.damagePlayer(p, 60000));
        ways.put("map change", p -> MapTransfers.transfer(p, 302, null));
        ways.put("revive", MapTransfers::revive);
        ways.put("quit", p -> send(p, 152));
        ways.put("disconnect", p -> p.getUser().dispose());
        ways.put("quit and disconnect", p -> {
            send(p, 152);
            p.getUser().dispose();
        });
        ways.put("channel change", p -> send(p, 164, 2, 1));

        for (java.util.Map.Entry<String, Leave> way : ways.entrySet()) {
            for (int stage = 0; stage < 4; stage++) { // asked, was asked, trading, trading and confirmed
                clear(a);
                clear(b);
                a.setZed(1000);
                b.setZed(1000);
                put(equip(a), 0, rare());
                if (stage < 2) {
                    client(a).reset();
                    client(b).reset();
                    if (stage == 0) ask(a, b);
                    else ask(b, a);
                } else {
                    start(a, b);
                    offer(a, 0, 0, 0, sword, 1);
                    zed(b, 10);
                    if (stage == 3) confirm(a);
                }
                Client ca = client(a);
                way.getValue().run(a);
                String what = way.getKey() + " at stage " + stage;
                if (stage >= 2) {
                    check(client(b).cancelled == 1 && !client(b).open, what + ": b was not told");
                    confirm(b);
                    check(ca.completed + client(b).completed == 0, what + ": completed");
                } else if (!way.getKey().equals("close")) {
                    if (stage == 1) check(client(b).lastResult == 3, what + ": b was not told");
                    else {
                        answer(b, a, true);
                        check(!client(b).open && !ca.open, what + ": opened");
                    }
                } else if (stage == 1) {
                    answer(a, b, false);
                }
                check(Trades.describe(a).equals("no trade") || way.getKey().equals("close"), what + ": " + Trades.describe(a));
                check(count(a, sword) == 1 && count(b, sword) == 0 && a.getZed() == 1000 && b.getZed() == 1000, what + ": items");

                if (a.getUser().getSession() == null || Backbone.getPlayer(1) == null) {
                    a.getUser().dispose();
                    check(channel.getPlayers().get(1) == null, what + ": still in the channel");
                    Player saved = load(1);
                    check(count(saved, sword) == 1 && saved.getZed() == 1000, what + ": saved");
                    a = enter(1);
                }
                a.setHp(a.getMaxHp());
                Trades.cancel(a);
                Trades.cancel(b);
                if (a.getUser().getChannel() != channel) send(a, 164, 2, 0);
                if (a.getMap() != map) MapTransfers.transfer(a, StartMap, null);
                check(map.getPlayers().get(1) == a, what + ": back");
            }
        }

        // the item mall is a map of its own, with everyone in it but nobody visible
        start(a, b);
        CashShop.enter(a);
        CashShop.enter(b);
        check(CashShop.isInside(a) && a.getMap() == b.getMap(), "in the item mall");
        confirm(a);
        confirm(b);
        check(client(a).completed == 0, "traded in the item mall");
        ask(a, b);
        check(!client(b).asked, "asked in the item mall");
        CashShop.leave(a);
        CashShop.leave(b);
        check(a.getMap() == map && b.getMap() == map, "back from the item mall");

        // reconnected characters are different objects
        start(a, b);
        a.getUser().dispose();
        a = enter(1);
        confirm(b);
        confirm(a);
        check(client(a).completed == 0 && client(b).cancelled >= 1, "traded with the next session");
        for (Player p : new Player[]{a, b, c}) p.getUser().dispose();
        check(map.getPlayers().isEmpty(), "map is empty");
    }

    private static void together(Runnable... tasks) throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread[] threads = new Thread[tasks.length];
        for (int i = 0; i < tasks.length; i++) {
            Runnable task = tasks[i];
            threads[i] = new Thread(() -> {
                try {
                    ready.await();
                    task.run();
                } catch (Throwable t) {
                    error.compareAndSet(null, t);
                }
            });
            threads[i].setDaemon(true);
            threads[i].start();
        }
        ready.countDown();
        for (Thread t : threads) {
            t.join(60_000);
            if (t.isAlive()) {
                for (StackTraceElement e : t.getStackTrace()) System.out.println("\tat " + e);
                throw new AssertionError("deadlock");
            }
        }
        if (error.get() != null) throw new AssertionError(error.get());
    }

    /**
     * The last confirmation at the same moment as something that takes the items away
     */
    private static void races() throws Exception {
        List<Leave> rivals = List.of(
                TradeTest::confirm,
                TradeTest::close,
                p -> p.getUser().dispose(),
                p -> send(p, 152),
                p -> MapTransfers.transfer(p, 302, null),
                p -> Combat.damagePlayer(p, 60000),
                p -> send(p, 53, 1, 0, 1, 0, 2, sword, 1, 0, 1, 9), // move
                p -> send(p, 234, 1, 0, 1, 0, 2, sword), // destroy
                p -> PlayerGains.gainZed(p, -500),
                p -> {
                    try (Connection con = pool.getConnection()) {
                        p.getUser().save(con);
                    } catch (NullPointerException ignored) {
                    }
                });
        int[] completed = new int[rivals.size()];
        for (int round = 0; round < 1500; round++) {
            Player a = enter(4), b = enter(5);
            clear(a);
            clear(b);
            a.setZed(1000);
            b.setZed(1000);
            put(equip(a), 0, rare());
            put(items(b), 0, new Item(potion, 50));
            try (Connection con = pool.getConnection()) {
                Player.saveTogether(con, a, b);
            }
            start(a, b);
            offer(a, 0, 0, 0, sword, 1);
            zed(a, 700);
            offer(b, 0, 1, 0, potion, 20);
            int kind = round % rivals.size();
            Leave rival = rivals.get(kind);
            if (kind != 0) confirm(a);
            Client ca = client(a), cb = client(b);
            together(() -> confirm(b), () -> {
                try {
                    rival.run(a);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            boolean done = cb.completed == 1;
            String what = "race " + kind + " in round " + round + (done ? ", completed" : ", cancelled");
            check(ca.completed == cb.completed, what + " for only one");
            check(done || kind == 0 || kind == 9 || cb.cancelled >= 1, what + " without a word");
            if (kind == 0 || kind == 9) check(done, what);
            if (done) completed[kind]++;
            int lost = kind == 8 && a.getZed() + b.getZed() != 2000 ? 500 : 0;
            check(a.getZed() + b.getZed() + lost == 2000 && a.getZed() >= 0, what + ": money " + a.getZed() + " " + b.getZed());
            check(b.getZed() == (done ? 1700 : 1000), what + ": money of b");
            check(count(a, potion) == (done ? 20 : 0) && count(b, potion) == (done ? 30 : 50), what + ": potions");
            check(count(b, sword) == (done ? 1 : 0), what + ": sword of b");
            check(count(a, sword) == (done || kind == 7 ? 0 : 1), what + ": sword of a");
            // as if the server crashed now: each of them may be older than the other only if nothing was traded
            check(sql("select sum(money) from players where id in (4, 5)") <= 2000, what + ": money in the database");
            check(sql("select sum(quantity) from storage where item_id = " + potion + " and player_id in (4, 5)") == 50, what + ": potions in the database");
            check(sql("select coalesce(sum(quantity), 0) from storage where item_id = " + sword + " and player_id in (4, 5)") == (kind == 7 && !done ? sql("select count(*) from storage where item_id = " + sword + " and player_id = 4") : 1), what + ": sword in the database");
            Trades.cancel(a);
            Trades.cancel(b);
            a.getUser().dispose();
            b.getUser().dispose();
            check(Trades.describe(a).equals("no trade") && Trades.describe(b).equals("no trade"), what + ": left over");
        }
        System.out.println("completed per race: " + Arrays.toString(completed));
        check(completed[0] == 150, "simultaneous confirmations");
    }

    /**
     * Players doing everything at random. Items are only moved by trades, so their sum must be the same at any moment, in
     * memory and in the database
     */
    private static void chaos() throws Exception {
        final int first = 6, players = 7, potions = 60 * players, zed = 5000 * players;
        AtomicReference<Player[]> online = new AtomicReference<>(new Player[players]);
        for (int i = 0; i < players; i++) {
            Player p = enter(first + i);
            online.get()[i] = p;
            clear(p);
            p.setZed(5000);
            put(items(p), 0, new Item(potion, 60));
            put(equip(p), 0, rare());
            put(equip(p), 1, new Item(sword));
            try (Connection con = pool.getConnection()) {
                p.save(con);
            }
        }
        Player[] all = online.get();
        String where = " player_id between " + first + " and " + (first + players - 1);
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicInteger completed = new AtomicInteger(), reads = new AtomicInteger(), rounds = new AtomicInteger();

        Runnable[] tasks = new Runnable[players + 3];
        for (int i = 0; i < players; i++) {
            int me = i;
            tasks[i] = () -> {
                Random r = new Random(me);
                long end = System.nanoTime() + 15_000_000_000L;
                while (System.nanoTime() < end) {
                    Player p = all[me], q;
                    synchronized (all) {
                        q = all[r.nextInt(players)];
                    }
                    Client client = client(p);
                    rounds.incrementAndGet();
                    try {
                        switch (r.nextInt(60)) {
                            case 0:
                                close(p);
                                break;
                            case 1:
                                MapTransfers.transfer(p, r.nextBoolean() ? 302 : StartMap, null);
                                break;
                            case 2:
                                MapTransfers.transfer(p, StartMap, null);
                                break;
                            case 3: {
                                User user = p.getUser();
                                if (r.nextBoolean()) send(p, 152);
                                user.dispose();
                                completed.addAndGet(client.completed);
                                Player next = enter(first + me);
                                synchronized (all) {
                                    all[me] = next;
                                }
                                break;
                            }
                            case 4:
                                Combat.damagePlayer(p, 60000);
                                MapTransfers.revive(p);
                                MapTransfers.transfer(p, StartMap, null);
                                break;
                            case 5:
                            case 6: { // the client has no reason to do this in a trade, but it can
                                int slot = r.nextInt(3);
                                Item item = items(p).getItem(slot);
                                if (item != null) send(p, 53, 1, 1, 1, slot, 2, item.getId(), 1, 1, 1, r.nextInt(5));
                                break;
                            }
                            case 7:
                                try (Connection con = pool.getConnection()) {
                                    p.getUser().save(con);
                                }
                                break;
                            default:
                                if (!client.open) {
                                    if (client.asked && r.nextInt(4) > 0) answer(p, findPlayer(all, client.askedBy), r.nextInt(5) > 0);
                                    else if (q.getUser() != null) ask(p, q);
                                } else if (r.nextInt(3) == 0) {
                                    confirm(p);
                                } else if (r.nextInt(4) == 0) {
                                    zed(p, 1 + r.nextInt(2000));
                                } else {
                                    int tab = r.nextInt(2), slot = r.nextInt(5);
                                    Item item = (tab == 0 ? equip(p) : items(p)).getItem(slot);
                                    if (item != null) offer(p, r.nextInt(8), tab, slot, item.getId(), 1 + r.nextInt(item.getQuantity()));
                                }
                        }
                    } catch (SQLException e) {
                        throw new RuntimeException(e);
                    }
                }
            };
        }
        tasks[players] = () -> { // UserSaveTask
            while (running.get()) {
                for (int i = 0; i < players; i++) {
                    Player p;
                    synchronized (all) {
                        p = all[i];
                    }
                    try (Connection con = pool.getConnection()) {
                        con.setAutoCommit(false);
                        p.getUser().save(con);
                    } catch (NullPointerException ignored) { // disconnected meanwhile, the real task expects this too
                    } catch (SQLException e) {
                        throw new RuntimeException(e);
                    }
                }
            }
        };
        tasks[players + 1] = () -> { // what would be left after a crash
            while (running.get()) {
                try {
                    long money = sql("select sum(money) from players where id between " + first + " and " + (first + players - 1));
                    long n = sql("select sum(quantity) from storage where item_id = " + potion + " and" + where);
                    long swords = sql("select count(*) from storage where item_id = " + sword + " and" + where);
                    if (money != zed || n != potions || swords != 2 * players) {
                        throw new AssertionError("in the database: " + money + " zed, " + n + " potions, " + swords + " swords");
                    }
                    reads.incrementAndGet();
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                }
            }
        };
        tasks[players + 2] = () -> {
            try {
                Thread.sleep(15_500);
            } catch (InterruptedException ignored) {
            }
            running.set(false);
        };
        together(tasks);

        long money = 0, n = 0, swords = 0, rare = 0;
        for (Player p : all) {
            completed.addAndGet(client(p).completed);
            money += p.getZed();
            n += count(p, potion);
            swords += count(p, sword);
            rare += equip(p).findItem(i -> i.getId() == sword && TradeOffer.sameStats(i, rare())).count();
            check(p.getZed() >= 0, "negative money");
        }
        System.out.println(rounds + " actions, " + completed + " sides of a trade completed, " + reads + " looks at the database");
        check(money == zed && n == potions && swords == 2 * players && rare == players, "in memory: " + money + " zed, " + n + " potions, " + swords + " swords, " + rare + " with stats");
        check(completed.get() > 200 && completed.get() % 2 == 0, "completed trades");
        for (Player p : all) p.getUser().dispose();
        for (Player p : all) check(Trades.describe(p).equals("no trade"), "left over");
    }

    private static Player findPlayer(Player[] all, int id) {
        synchronized (all) {
            for (Player p : all) {
                if (p.getId() == id) return p;
            }
        }
        throw new AssertionError("no player " + id);
    }
}
