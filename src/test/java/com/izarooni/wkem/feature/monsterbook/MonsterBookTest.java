package com.izarooni.wkem.feature.monsterbook;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.ScriptRunner;
import org.apache.mina.core.filterchain.IoFilterAdapter;
import org.apache.mina.core.session.DummySession;
import org.apache.mina.core.session.IoSession;
import org.apache.mina.core.write.WriteRequest;

import java.io.File;
import java.io.InputStream;
import java.io.FileReader;
import java.io.Reader;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Run from the project directory
 */
public class MonsterBookTest {

    private static final List<EndianReader> sent = new ArrayList<>();
    private static int checks;

    private static void check(boolean condition, String what) {
        checks++;
        if (!condition) throw new AssertionError(what);
    }

    private static void equal(long expected, long actual, String what) {
        check(expected == actual, what + ": expected " + expected + " got " + actual);
    }

    private static int bag(User user, int item) {
        return PlayerGains.countItem(user.getPlayer(), (short) item);
    }

    private static User newUser(int playerID) {
        DummySession session = new DummySession();
        session.getFilterChain().addLast("capture", new IoFilterAdapter() {
            @Override
            public void filterWrite(NextFilter next, IoSession s, WriteRequest request) {
                EndianReader packet = new EndianReader(((EndianWriter) request.getMessage()).array());
                int opcode = packet.readShort();
                packet.seek(0);
                // the bag sends its own packets
                if (opcode != 71 && (opcode < 357 || opcode > 360)) return;
                synchronized (sent) {
                    sent.add(packet);
                }
            }
        });
        User user = new User(session);
        Player player = new Player();
        player.setId(playerID);
        player.setUsername("tester" + playerID);
        player.setUser(user);
        user.setPlayer(player);
        return user;
    }

    /**
     * Same steps as ServerHandler
     */
    private static void receive(User user, int opcode, byte[] body) throws Exception {
        PacketRequest request = PacketOperations.handlerOf(opcode).getDeclaredConstructor().newInstance();
        request.setUser(user);
        if (request.process(new EndianReader(body))) request.run();
    }

    private static EndianReader next(int opcode, int length) {
        check(!sent.isEmpty(), "no packet, expected " + opcode);
        EndianReader r = sent.remove(0);
        equal(opcode, r.readShort(), "opcode");
        equal(length, r.available(), "body length of " + opcode);
        return r;
    }

    private static byte[] register(int book, int item, int index) {
        EndianWriter w = new EndianWriter();
        w.write(book);
        w.write(3);
        w.writeShort(item);
        w.write(index);
        equal(5, w.length(), "client packet 357");
        return w.array();
    }

    private static byte[] list(int tab, int... ids) {
        EndianWriter w = new EndianWriter();
        w.write(tab);
        for (int i = 0; i < 6; i++) w.writeShort(i < ids.length ? ids[i] : 0);
        equal(13, w.length(), "client packet 358");
        return w.array();
    }

    private static byte[] transform(int id, int cost, int slot) {
        EndianWriter w = new EndianWriter();
        w.writeShort(id);
        w.write(cost);
        w.write(slot);
        equal(4, w.length(), "client packet 359");
        return w.array();
    }

    private static byte[] withdraw(int id, int item, int slot, int index) {
        EndianWriter w = new EndianWriter();
        w.writeShort(id);
        w.writeShort(item);
        w.write(slot);
        w.write(index);
        equal(6, w.length(), "client packet 360");
        return w.array();
    }

    private static void testData() throws Exception {
        equal(13, MonsterBook.getCollections().size(), "collections");
        HashSet<Integer> places = new HashSet<>();
        HashSet<Integer> transformNpc = new HashSet<>();

        byte[] skills;
        try (InputStream in = DataReader.openFile(DataReader.getFile("basemagicdata.dat"))) {
            skills = in.readAllBytes();
        }
        for (CardCollection c : MonsterBook.getCollections()) {
            check(c.position >= 0 && c.position < 6, "position of " + c);
            check(places.add((c.cash ? 1000 : 0) + c.page * 10 + c.position), "place is used twice " + c);
            equal(1, c.transformCost, "cost of " + c);
            // the skill of the card must turn the player into the monster of the collection
            EndianReader r = new EndianReader(skills);
            int count = r.readInt(5), found = -1;
            for (int i = 0; i < count; i++) {
                if (r.readInt(9 + i * 21060) == c.skillID) {
                    r.seek(9 + i * 21060 + 19804);
                    found = r.readShort() & 0xFFFF;
                    equal(c.cash ? 3600 : 1800, r.readInt(9 + i * 21060 + 1244), "seconds of the skill of " + c);
                }
            }
            equal(c.id, found, "monster of the skill of " + c);
            transformNpc.add(found);
            for (short card : c.cards) check(MonsterBook.getCollectionOfCard(card) == c, "card " + card);
        }
        equal(13, transformNpc.size(), "monsters");

        CardCollection puma = MonsterBook.getCollection(21);
        check(puma.name.equals("Yellow Puma") && !puma.cash && puma.page == 1 && puma.getSlot() == 2, puma.toString());
        check(puma.cards[0] == 4480 && puma.cards[1] == 4481 && puma.cards[2] == 4482, "puma cards");
        equal(40, puma.skillID, "puma skill");
        CardCollection woman = MonsterBook.getCollection(127);
        check(woman.page == 2 && woman.getSlot() == 1, woman.toString());
        CardCollection mark = MonsterBook.getCollection(185);
        check(mark.cash && mark.cards[0] == 4506 && mark.cards[2] == 4506 && mark.skillID == 166, mark.toString());
        check(MonsterBook.isTransformSkill(40) && !MonsterBook.isTransformSkill(41), "transform skills");
    }

    private static void testRegister() throws Exception {
        User user = newUser(7);
        CardBook book = MonsterBook.getBook(user.getPlayer());

        receive(user, 357, register(1, 4480, 0));
        equal(1, next(357, 1).readByte(), "register without the item");
        PlayerGains.giveItem(user.getPlayer(), (short) 4480, 2);
        receive(user, 357, register(2, 4480, 0));
        equal(2, next(357, 1).readByte(), "normal card in the cash book");
        receive(user, 357, register(1, 1, 0));
        equal(2, next(357, 1).readByte(), "not a card");
        receive(user, 357, register(1, 0, 0));
        equal(2, next(357, 1).readByte(), "item 0");
        receive(user, 357, register(1, 0xFFFF, 0));
        equal(2, next(357, 1).readByte(), "item 65535");
        equal(2, bag(user, 4480), "cards kept");

        receive(user, 357, register(1, 4480, 0));
        equal(0, next(357, 1).readByte(), "register");
        EndianReader r = next(358, 3 + 12);
        equal(0, r.readByte(), "status");
        r.readByte();
        equal(1, r.readByte(), "entries");
        int[] expected = {4480, 1, 0, 0, 0, 0};
        for (int e : expected) equal(e, r.readShort(), "entry");
        equal(1, bag(user, 4480), "card taken");
        equal(1, book.count((short) 4480), "card added");
        check(sent.isEmpty(), "extra packets");

        // short packet
        receive(user, 357, new byte[4]);
        receive(user, 358, new byte[12]);
        receive(user, 359, new byte[3]);
        receive(user, 360, new byte[5]);
        check(sent.isEmpty(), "short packets are ignored");
    }

    private static void testList() throws Exception {
        User user = newUser(8);
        CardBook book = MonsterBook.getBook(user.getPlayer());
        receive(user, 358, list(0, 421, 21, 115, 531, 24, 106));
        EndianReader r = next(358, 3);
        equal(0, r.readByte(), "status");
        r.readByte();
        equal(0, r.readByte(), "empty page");

        for (CardCollection c : MonsterBook.getCollections()) {
            for (short card : c.cards) if (book.count(card) == 0) book.add(card, card);
        }
        receive(user, 358, list(0, 421, 21, 115, 531, 24, 106));
        r = next(358, 3 + 6 * 12);
        r.skip(2);
        equal(6, r.readByte(), "full page");
        for (int id : new int[]{421, 21, 115, 531, 24, 106}) {
            for (short card : MonsterBook.getCollection(id).cards) {
                equal(card, r.readShort(), "item");
                equal(card, r.readShort(), "quantity");
            }
        }
        receive(user, 358, list(1, 185, 21, 185, 9999));
        r = next(358, 3 + 12);
        r.skip(2);
        equal(1, r.readByte(), "only the cash collection, once");
        for (int i = 0; i < 6; i++) equal(4506, r.readShort(), "same card 3 times");
        // more than the client's buffer is never sent
        equal(2 + 3 + 72, MonsterBookPackets.getCardList(0, book, MonsterBook.getCollections()).length(), "limit");
    }

    private static void testTransform() throws Exception {
        User user = newUser(9);
        Player player = user.getPlayer();
        CardBook book = MonsterBook.getBook(player);

        receive(user, 359, transform(21, 1, 2));
        check(sent.isEmpty(), "not in a map");

        Map map = new Map(301);
        player.setMap(map);
        map.getPlayers().put(player.getId(), player);
        User other = newUser(10);
        map.getPlayers().put(10, other.getPlayer());

        receive(user, 359, transform(21, 0, 2));
        equal(2, next(359, 5).readByte(), "no cards");
        book.add((short) 4480, 2);
        book.add((short) 4481, 1);
        receive(user, 359, transform(21, 0, 2));
        equal(1, next(359, 5).readByte(), "incomplete set");
        equal(2, book.count((short) 4480), "nothing used");
        receive(user, 359, transform(22, 1, 2));
        equal(255, next(359, 5).readByte() & 0xFF, "unknown collection");
        book.add((short) 4482, 1);
        player.setHp(0);
        receive(user, 359, transform(21, 1, 2));
        equal(255, next(359, 5).readByte() & 0xFF, "dead");
        player.setHp(50);

        // cost 0 and slot 6 are lies
        receive(user, 359, transform(21, 0, 6));
        EndianReader r = next(359, 5);
        equal(0, r.readByte(), "transform");
        r.skip(2);
        equal(1, r.readByte(), "cost at 3");
        equal(2, r.readByte(), "slot at 4");
        equal(1, book.count((short) 4480), "card a");
        equal(0, book.count((short) 4481), "card b");
        for (int i = 0; i < 2; i++) { // both players see it
            r = next(71, 26);
            equal(0, r.readByte(), "target type");
            equal(9, r.readShort(), "source");
            equal(9, r.readShort(), "target at 3");
            equal(40, r.readShort(), "skill at 5");
            equal(1, r.readByte(), "level at 7");
            r.seek(2 + 18);
            check(r.readFloat() == 2.8f && r.readFloat() == 16f, "speed at 18 and 22");
        }

        book.add((short) 4506, 2);
        receive(user, 359, transform(185, 1, 1));
        equal(0, next(359, 5).readByte(), "cash");
        equal(1, book.count((short) 4506), "cash card is used once");
        equal(166, sent.remove(0).readInt(7) & 0xFFFF, "cash skill");
        sent.clear();
    }

    private static void testWithdraw() throws Exception {
        User user = newUser(11);
        CardBook book = MonsterBook.getBook(user.getPlayer());
        receive(user, 360, withdraw(21, 4481, 2, 1));
        equal(2, next(360, 3).readByte(), "no card");
        book.add((short) 4481, 2);
        book.add((short) 4506, 1);
        receive(user, 360, withdraw(115, 4481, 3, 1));
        equal(255, next(360, 3).readByte() & 0xFF, "card of another collection");
        receive(user, 360, withdraw(185, 4506, 1, 0));
        equal(255, next(360, 3).readByte() & 0xFF, "cash card");
        Storage bag = user.getPlayer().getStorage().get(StorageType.Item);
        List<Item> filler = new ArrayList<>();
        for (int i = 0; i < bag.getCapacity(); i++) filler.add(new Item((short) 4500));
        for (int i = 0; i < bag.getCapacity(); i++) bag.putItem((byte) i, filler.get(i));
        receive(user, 360, withdraw(21, 4481, 2, 1));
        equal(4, next(360, 3).readByte(), "bag full");
        equal(2, book.count((short) 4481), "kept");
        filler.forEach(bag::removeItem);
        receive(user, 360, withdraw(21, 4481, 6, 0));
        EndianReader r = next(360, 3);
        equal(0, r.readByte(), "withdraw");
        equal(2, r.readByte(), "slot");
        equal(1, r.readByte(), "card index");
        equal(1, book.count((short) 4481), "book");
        equal(1, bag(user, 4481), "bag");

        // the client answers the inventory packet of the card with a request to register it
        receive(user, 357, register(1, 4481, 1));
        check(sent.isEmpty(), "ignored");
        equal(1, bag(user, 4481), "still in the bag");
        receive(user, 357, register(1, 4481, 1));
        equal(0, next(357, 1).readByte(), "but it can be registered by hand");
        next(358, 3 + 12);
        equal(2, book.count((short) 4481), "back in the book");
    }

    private static void testConcurrency() throws Exception {
        Player player = newUser(12).getPlayer();
        CardBook book = MonsterBook.getBook(player);
        short card = 4500;
        check(PlayerGains.giveItem(player, card, 100), "space for 100 cards");
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            boolean in = t % 2 == 0;
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (int i = 0; i < 20000; i++) {
                    if (in) MonsterBook.register(player, 1, card);
                    else MonsterBook.withdraw(player, MonsterBook.getCollection(531), card);
                }
            });
            threads.add(thread);
            thread.start();
        }
        start.countDown();
        for (Thread thread : threads) thread.join();
        equal(100, book.count(card) + PlayerGains.countItem(player, card), "cards after 160000 moves");

        check(!book.add(card, -1) && !book.remove(card, -1) && !book.add(card, 0), "invalid quantities");
        check(!book.add(card, Integer.MAX_VALUE), "overflow");
        CardBook full = new CardBook();
        check(full.add(card, 65535) && !full.add(card, 1), "limit");
    }

    private static void testDrops() {
        Player player = newUser(13).getPlayer();
        double chance = MonsterBook.cardDropChance;
        MonsterBook.cardDropChance = 1;
        HashSet<Short> cards = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            short card = MonsterBook.onNpcKilled(player, 21);
            cards.add(card);
            check(PlayerGains.takeItem(player, card, 1), "card in the bag");
        }
        check(cards.size() == 3 && cards.contains((short) 4480), "all 3 cards drop");
        equal(0, MonsterBook.rollCardDrop(185), "cash cards don't drop");
        equal(0, MonsterBook.rollCardDrop(-1), "monster without cards");
        MonsterBook.cardDropChance = 0;
        equal(0, MonsterBook.rollCardDrop(21), "no chance");
        MonsterBook.cardDropChance = chance;
    }

    private static void testStorage(MonsterBookFeature feature) throws Exception {
        try (Connection con = DriverManager.getConnection("jdbc:h2:mem:monsterbook", "root", "")) {
            for (int i = 0; i < 2; i++) { // scripts must be repeatable
                try (Reader in = new FileReader("src/main/resources/db/init.sql")) {
                    ScriptRunner.eval(con, in);
                }
                for (String script : feature.migrations()) {
                    try (Reader in = new FileReader("src/main/resources/" + script)) {
                        ScriptRunner.eval(con, in);
                    }
                }
            }
            try (Statement st = con.createStatement()) {
                st.execute("insert into users values (1, 'a', 'b')");
                st.execute("insert into players (account_id, id, username, hair, eyes, gender) values (1, 5, 'a', 0, 0, 1)");
            }
            Player player = newUser(5).getPlayer();
            feature.load(con, player);
            MonsterBook.getBook(player).add((short) 4480, 3);
            MonsterBook.getBook(player).add((short) 4838, 65535);
            feature.save(con, player);
            feature.save(con, player);

            Player again = newUser(5).getPlayer();
            feature.save(con, again); // not loaded, must not erase
            feature.load(con, again);
            equal(3, MonsterBook.getBook(again).count((short) 4480), "loaded");
            equal(65535, MonsterBook.getBook(again).count((short) 4838), "loaded");
            MonsterBook.getBook(again).remove((short) 4480, 3);
            feature.save(con, again);
            try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("select count(*) from monsterbook_cards")) {
                rs.next();
                equal(1, rs.getInt(1), "rows");
            }
            try (Statement st = con.createStatement()) {
                st.execute("delete from players");
                try (ResultSet rs = st.executeQuery("select count(*) from monsterbook_cards")) {
                    rs.next();
                    equal(0, rs.getInt(1), "rows of a deleted player");
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        DataReader.createCache();
        MonsterBookFeature feature = new MonsterBookFeature();
        feature.init();

        testData();
        testRegister();
        testList();
        testTransform();
        testWithdraw();
        testConcurrency();
        testDrops();
        testStorage(feature);
        System.out.println("OK, " + checks + " checks");
    }
}
