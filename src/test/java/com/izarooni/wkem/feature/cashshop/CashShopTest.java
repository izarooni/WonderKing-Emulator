package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.LoginPacketCreator;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.service.ServerHandler;
import com.izarooni.wkem.util.ScriptRunner;
import com.izarooni.wkem.util.Trunk;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;
import org.h2.jdbcx.JdbcConnectionPool;

import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Drives the packet handlers through {@link ServerHandler} with an in-memory database. Run from the project directory.
 */
public class CashShopTest {

    private static int checks;
    private static int MENS_HAT, WOMENS_HAT; // any that are sold

    private static int findHat(int sexNo) {
        return CashCatalogue.getProducts().stream().map(p -> ItemFactory.getBaseItem(p.itemID))
                .filter(t -> t.slotNo == 1 && t.sexNo == sexNo && t.levelRequirement < 2)
                .mapToInt(t -> (int) t.id).min().orElseThrow(AssertionError::new);
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static void equal(Object expected, Object actual, String what) {
        check(expected.equals(actual), what + ": expected " + expected + " but got " + actual);
    }

    /**
     * Applies packets at the offsets the client reads them from
     */
    private static class Client extends DummySession {
        final List<byte[]> received = new ArrayList<>();
        List<byte[]> login;
        final TreeMap<Integer, String> inventory = new TreeMap<>(), equipped = new TreeMap<>();
        int balance, points;
        User user;
        ServerHandler handler;

        static int u8(byte[] b, int i) {
            return b[2 + i] & 0xFF;
        }

        static int u16(byte[] b, int i) {
            return u8(b, i) | u8(b, i + 1) << 8;
        }

        static int i32(byte[] b, int i) {
            return u16(b, i) | u16(b, i + 2) << 16;
        }

        static int opcode(byte[] b) {
            return u16(b, -2);
        }

        @Override
        public synchronized WriteFuture write(Object message) {
            byte[] b = ((EndianWriter) message).array();
            received.add(b);
            switch (opcode(b)) {
                case 255:
                    if (u8(b, 0) != 0) break;
                    balance = i32(b, 1);
                    points = i32(b, 5);
                    size(b, readEntries(b, 9, inventory));
                    break;
                case 256:
                    if (u8(b, 0) == 0) balance = i32(b, 1);
                    break;
                case 259:
                    if (u8(b, 0) == 0) size(b, readEntries(b, 1, inventory));
                    break;
                case 261:
                    if (u8(b, 0) != 0) break;
                    put(inventory, u8(b, 1), u16(b, 2), u16(b, 4), u8(b, 6), i32(b, 7));
                    put(equipped, u8(b, 11), u16(b, 12), 1, u8(b, 14), i32(b, 15));
                    size(b, 19);
                    break;
                case 262:
                    if (u8(b, 0) != 0) break;
                    put(equipped, u8(b, 1), u16(b, 2), 1, u8(b, 4), i32(b, 5));
                    put(inventory, u8(b, 9), u16(b, 10), u16(b, 12), u8(b, 14), i32(b, 15));
                    size(b, 19);
                    break;
                case 263: {
                    inventory.clear();
                    equipped.clear();
                    balance = i32(b, 0);
                    points = i32(b, 4);
                    check(u8(b, 8) <= 5, "cash bags");
                    size(b, readEntries(b, readEntries(b, 9, inventory), equipped));
                    break;
                }
                case 266:
                    size(b, readEntries(b, 0, inventory));
                    break;
                case 267:
                    size(b, readEntries(b, 0, equipped));
                    break;
                case 268:
                    if (u8(b, 0) != 0) break;
                    check(u8(b, 1) <= 10, "268 count");
                    size(b, readEntries(b, 1, inventory));
                    break;
                case 273:
                    if (u8(b, 0) != 0) break;
                    put(inventory, u8(b, 1), u16(b, 2), u16(b, 4), u8(b, 6), i32(b, 7));
                    put(inventory, u8(b, 11), u16(b, 12), u16(b, 14), u8(b, 16), i32(b, 17));
                    size(b, 21);
                    break;
                case 313:
                    size(b, readEntries(b, readEntries(b, 0, inventory), equipped));
                    break;
            }
            return null;
        }

        private static void size(byte[] b, int expected) {
            equal(expected, b.length - 2, "body size of " + opcode(b));
        }

        private static int readEntries(byte[] b, int at, Map<Integer, String> to) {
            int count = u8(b, at++);
            for (int i = 0; i < count; i++, at += 10) {
                put(to, u8(b, at), u16(b, at + 1), u16(b, at + 3), u8(b, at + 5), i32(b, at + 6));
            }
            return at;
        }

        private static void put(Map<Integer, String> to, int slot, int item, int quantity, int duration, int start) {
            if (item == 0) to.remove(slot);
            else to.put(slot, item + "x" + quantity + "/" + duration + "@" + start);
        }

        /**
         * @return packets received in reply
         */
        List<byte[]> send(EndianWriter w) throws Exception {
            received.clear();
            EndianReader reader = new EndianReader(w.array());
            handler.messageReceived(this, reader);
            return new ArrayList<>(received);
        }

        byte[] sendFor(int opcode, EndianWriter w) throws Exception {
            return find(send(w), opcode);
        }

        int slotOf(int item) {
            for (Map.Entry<Integer, String> e : inventory.entrySet()) {
                if (e.getValue().startsWith(item + "x")) return e.getKey();
            }
            throw new AssertionError("no item " + item + " in " + inventory);
        }
    }

    private static byte[] find(List<byte[]> packets, int opcode) {
        for (byte[] b : packets) if (Client.opcode(b) == opcode) return b;
        throw new AssertionError("no packet " + opcode);
    }

    private static EndianWriter request(int opcode) {
        EndianWriter w = new EndianWriter();
        w.writeShort(opcode);
        w.skip(4);
        return w;
    }

    private static EndianWriter slotItem(int opcode, int slot, int item) {
        EndianWriter w = request(opcode);
        w.write(slot);
        w.writeShort(item);
        return w;
    }

    private static EndianWriter slotItem(int opcode, int slot, int item, int last) {
        EndianWriter w = slotItem(opcode, slot, item);
        w.write(last);
        return w;
    }

    private static EndianWriter map(int id) {
        EndianWriter w = request(274);
        w.writeShort(id);
        return w;
    }

    /**
     * @param products item, quantity, duration
     */
    private static EndianWriter buy(int currency, int... products) {
        EndianWriter w = request(255);
        w.write(currency);
        w.write(products.length / 3);
        for (int i = 0; i < products.length; i += 3) {
            w.writeShort(products[i]);
            w.writeShort(products[i + 1]);
            w.write(products[i + 2]);
        }
        return w;
    }

    private static EndianWriter gift(int item, int quantity, int duration, String name) {
        EndianWriter w = request(256);
        w.write(0);
        w.writeShort(item);
        w.writeShort(quantity);
        w.write(duration);
        w.writeAsciiString(name, 20);
        return w;
    }

    private static EndianWriter megaphone(int slot, int item, String text) {
        EndianWriter w = slotItem(268, slot, item);
        w.write(text.length());
        w.writeAsciiString(text);
        w.write(0);
        return w;
    }

    private static void sql(String s) throws Exception {
        try (Connection con = Trunk.getConnection(); Statement st = con.createStatement()) {
            st.execute(s);
        }
    }

    private static long number(String s) throws Exception {
        try (Connection con = Trunk.getConnection(); Statement st = con.createStatement(); ResultSet rs = st.executeQuery(s)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static Client login(Channel channel, String account, String name) throws Exception {
        Client c = new Client();
        c.handler = new ServerHandler(channel);
        c.handler.sessionCreated(c);
        c.user = (User) c.getAttribute(User.SessionAttribute);
        EndianWriter w = request(25);
        w.writeAsciiString(account, 20);
        w.writeAsciiString("password", 32);
        w.write(0);
        w.write(0);
        w.writeAsciiString(name, 20);
        c.login = c.send(w);
        check(c.user.getPlayer() != null, "login of " + name);
        c.send(request(263));
        return c;
    }

    /**
     * What the client shows must be what is stored
     */
    private static void checkSync(Client c) throws Exception {
        TreeMap<Integer, String> inventory = new TreeMap<>(), equipped = new TreeMap<>();
        try (Connection con = Trunk.getConnection(); Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("select * from cash_items where player_id = " + c.user.getPlayer().getId())) {
            while (rs.next()) {
                (rs.getBoolean("equipped") ? equipped : inventory).put(rs.getInt("slot"),
                        rs.getInt("item_id") + "x" + rs.getInt("quantity") + "/" + rs.getInt("duration") + "@" + rs.getInt("start_time"));
            }
        }
        equal(inventory, c.inventory, "inventory");
        equal(equipped, c.equipped, "equipped");
        equal(number("select balance from cash_accounts where account_id = " + c.user.getId()), (long) c.balance, "balance");
    }

    private static String command(Client c, String name, String... args) throws Exception {
        return Commands.getCommands().get(name).handler.run(c.user.getPlayer(), args);
    }

    private static void testCatalogue() {
        equal(711, CashCatalogue.getProducts().size(), "products");
        CashProduct gacha = CashCatalogue.get((short) 5210);
        equal(5, gacha.options.size(), "options");
        equal(700, gacha.findOption(7, 0).price, "7 gacha stones");
        check(gacha.findOption(2, 0) == null, "2 gacha stones aren't sold");
        equal(249, CashCatalogue.get((short) 4479).findOption(1, 2).price, "7 days of pet food");
        equal(4, CashCatalogue.get((short) 5872).contents.size(), "December Set");
        CashProduct chest = CashCatalogue.get((short) 6095);
        equal(10, chest.rewards.size(), "Facebook Chest");
        equal((short) 5271, chest.pickReward(0).itemID, "first reward");
        equal((short) 5271, chest.pickReward(0.0099).itemID, "1% reward");
        equal((short) 5133, chest.pickReward(0.0101).itemID, "second reward");
        equal((short) 4834, chest.pickReward(0.999999999).itemID, "last reward");

        CashProduct sale = CashCatalogue.getProducts().stream().filter(p -> p.discountEnd != null).findFirst().orElseThrow(AssertionError::new);
        CashProduct.Option o = sale.options.get(0);
        int cut = o.price - (int) (o.price * sale.discount * 0.1);
        equal(cut - cut % 100, sale.getPrice(o, sale.discountEnd.minusSeconds(1)), "price on sale");
        equal(o.price, sale.getPrice(o, sale.discountEnd), "price after the sale");
        System.out.println("discounted product " + sale.itemID + ": " + o.price + " -> " + sale.getPrice(o, sale.discountEnd.minusDays(1)) + " until " + sale.discountEnd);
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
        pool.set(null, JdbcConnectionPool.create("jdbc:h2:mem:cashshop;DB_CLOSE_DELAY=-1", "root", ""));

        com.izarooni.wkem.io.Config.load(null);
        DataReader.createCache();
        try (Connection con = Trunk.getConnection()) {
            Trunk.migrate(con);
            for (int i = 0; i < 2; i++) { // the scripts must be repeatable
                for (String script : new CashShopFeature().migrations()) {
                    try (InputStreamReader r = new InputStreamReader(CashShopTest.class.getClassLoader().getResourceAsStream(script))) {
                        ScriptRunner.eval(con, r);
                    }
                }
            }
        }
        Features.init();
        testCatalogue();
        MENS_HAT = findHat(1);
        WOMENS_HAT = findHat(2);

        sql("insert into users values (default, 'one', 'password'), (default, 'two', 'password')");
        sql("insert into players (account_id, username, hair, eyes, gender, job, level) values (1, 'Alice', 1, 25, 1, 1, 10), (2, 'Bob', 1, 25, 2, 2, 10)");
        sql("insert into level_gifts select id, x.c1 from players cross join (values (5), (10)) x"); // has its own test
        Channel channel = new Channel(0, 0, "127.0.0.1", 0, 10); // any free port
        Client a = login(channel, "one", "Alice"), b = login(channel, "two", "Bob");
        Player alice = a.user.getPlayer(), bob = b.user.getPlayer();
        int home = alice.getMapId();

        // nothing can be bought outside of the shop
        equal("balance 10000, points 300", command(a, "cash", "10000", "300"), "cash command");
        equal(3, Client.u8(a.sendFor(255, buy(0, 5210, 1, 0)), 0), "buying outside");

        // enter
        List<byte[]> packets = a.send(map(999));
        equal(263, Client.opcode(packets.get(packets.size() - 2)), "the balance is sent first");
        byte[] enter = packets.get(packets.size() - 1);
        equal(60, Client.opcode(enter), "map transfer");
        equal(4, enter.length - 2, "enter size");
        equal(0, Client.u8(enter, 0), "enter status");
        equal(6, Client.u8(enter, 1), "enter kind");
        equal(999, Client.u16(enter, 2), "enter map");
        check(CashShop.isInside(alice), "inside");
        check(!channel.getMap(home).getPlayers().containsKey(alice.getId()), "left the map");
        equal(home, alice.getMapId(), "the saved map");
        equal(1, Client.u8(a.sendFor(60, map(999)), 0), "entering twice");

        // buy
        a.send(buy(0, MENS_HAT, 1, 4, 5210, 1, 0));
        equal(18, Client.u8(a.received.get(0), 0), "level 90 item");
        CashProduct hat = CashCatalogue.get((short) MENS_HAT), suit = CashCatalogue.get((short) 5040);
        a.sendFor(255, buy(0, MENS_HAT, hat.options.get(0).quantity, hat.options.get(0).duration, 3704, 1, 0));
        equal(10000 - hat.options.get(0).price - CashCatalogue.get((short) 3704).findOption(1, 0).price, a.balance, "balance after buying");
        equal(2, a.inventory.size(), "two items");
        checkSync(a);
        equal(8, Client.u8(a.sendFor(255, buy(0, MENS_HAT, 2, 4)), 0), "unknown option");
        equal(8, Client.u8(a.sendFor(255, buy(0, 1892, 1, 0)), 0), "item not on sale");
        equal(3, Client.u8(a.sendFor(255, buy(2, 3704, 1, 0)), 0), "unknown currency");
        equal(3, Client.u8(a.sendFor(255, buy(-1, 3704, 1, 0)), 0), "negative currency");
        equal(3, Client.u8(a.sendFor(255, buy(0)), 0), "empty basket");
        equal(2, Client.u8(a.sendFor(255, buy(1, 5078, 1, 0)), 0), "not enough points");
        EndianWriter truncated = request(255);
        truncated.write(0);
        truncated.write(8);
        truncated.writeShort(5078);
        equal(3, Client.u8(a.sendFor(255, truncated), 0), "truncated basket");
        checkSync(a);

        // sets, chests and points
        a.send(buy(0, 5872, 1, 0, 6095, 1, 0, 5040, suit.options.get(0).quantity, suit.options.get(0).duration));
        checkSync(a);
        a.send(buy(1, 3704, 1, 0));
        equal(300 - CashCatalogue.get((short) 3704).findOption(1, 0).price, a.points, "points");
        checkSync(a);

        // gifts
        EndianWriter name = request(276);
        name.writeAsciiString("Bob", 20);
        equal(0, Client.u8(a.sendFor(276, name), 0), "known name");
        name = request(276);
        name.writeAsciiString("bob' or 1=1", 20);
        equal(7, Client.u8(a.sendFor(276, name), 0), "unknown name");
        int before = a.balance;
        equal(14, Client.u8(a.sendFor(256, gift(MENS_HAT, hat.options.get(0).quantity, hat.options.get(0).duration, "Bob")), 0), "wrong gender");
        equal(7, Client.u8(a.sendFor(256, gift(3704, 1, 0, "Nobody")), 0), "nobody");
        equal(before, a.balance, "failed gifts are free");
        for (int i = 0; i < 6; i++) a.send(gift(3704, 1, 0, "Bob"));
        equal(before - 6 * CashCatalogue.get((short) 3704).findOption(1, 0).price, a.balance, "six gifts");
        checkSync(a);

        // leave
        a.send(map(home));
        check(!CashShop.isInside(alice) && channel.getMap(home).getPlayers().containsKey(alice.getId()), "back on the map");
        equal(2, Client.u8(find(a.received, 60), 1), "ordinary map transfer");
        equal(1, Client.u8(a.sendFor(60, map(998)), 0), "other maps are denied");

        // a player who was put in map 999 without entering the Item Mall
        channel.getMap(999).addEntity(alice);
        a.send(map(home));
        check(!CashShop.isInside(alice) && alice.getMapId() == 301, "out of a map 999 that was saved");
        channel.getMap(home).addEntity(alice);

        testGiftBox(b, bob);
        testLevelGifts(channel);

        // equip
        int slot = a.slotOf(MENS_HAT);
        b.received.clear();
        packets = a.send(slotItem(261, slot, MENS_HAT, 1));
        find(packets, 261);
        checkSync(a);
        equal(1, a.equipped.size(), "wears the hat");
        byte[] avatar = find(b.received, 47);
        equal(MENS_HAT, Client.u16(avatar, 2 + 40 + 2), "others see the hat");
        equal(MENS_HAT, alice.getStorage().get(StorageType.EquippedCash).getItems().iterator().next().getId() & 0xFFFF, "server view");
        equal(3, Client.u8(a.sendFor(261, slotItem(261, slot, MENS_HAT, 1)), 0), "equip twice");
        equal(3, Client.u8(a.sendFor(261, slotItem(261, a.slotOf(5040), 5040, 5)), 0), "wrong equip slot");
        equal(3, Client.u8(a.sendFor(261, slotItem(261, a.slotOf(3704), 3704, 0)), 0), "equip a megaphone");
        a.send(slotItem(261, a.slotOf(5040), 5040, 2));
        checkSync(a);
        command(a, "cashitem", "" + WOMENS_HAT); // for women
        equal(3, Client.u8(a.sendFor(261, slotItem(261, a.slotOf(WOMENS_HAT), WOMENS_HAT, 1)), 0), "hat of the other gender");
        short pants = 0;
        for (CashProduct p : CashCatalogue.getProducts()) {
            var t = ItemFactory.getBaseItem(p.itemID);
            if (t.slotNo == 5 && t.sexNo != 2) pants = p.itemID;
        }
        command(a, "cashitem", "" + pants);
        equal(3, Client.u8(a.sendFor(261, slotItem(261, a.slotOf(pants), pants, 5)), 0), "pants under a suit");
        checkSync(a);

        // unequip to a taken and to a chosen slot
        a.send(slotItem(262, 2, 5040, a.slotOf(3704)));
        checkSync(a);
        a.send(slotItem(261, a.slotOf(pants), pants, 5));
        equal(2, a.equipped.size(), "wears pants");
        equal(3, Client.u8(a.sendFor(261, slotItem(261, a.slotOf(5040), 5040, 2)), 0), "suit over pants");
        a.send(slotItem(262, 5, pants, 77));
        check(a.inventory.get(77).startsWith(pants + "x"), "chosen slot");
        equal(3, Client.u8(a.sendFor(262, slotItem(262, 1, 5040, 60)), 0), "unequip another item");
        equal(3, Client.u8(a.sendFor(262, slotItem(262, -1, 5040, 60)), 0), "unequip slot 255");
        checkSync(a);

        // swap with an equipped item of the same slot
        command(a, "cashitem", "" + MENS_HAT);
        slot = a.slotOf(MENS_HAT);
        String worn = a.equipped.get(1);
        a.send(slotItem(261, slot, MENS_HAT, 1));
        equal(worn, a.inventory.get(slot), "swapped hats");
        checkSync(a);

        // move
        slot = a.slotOf(3704);
        String mic = a.inventory.get(slot), other = a.inventory.get(77);
        a.send(slotItem(273, slot, 3704, 99));
        equal(mic, a.inventory.get(99), "moved");
        a.send(slotItem(273, 99, 3704, 77));
        equal(mic, a.inventory.get(77), "swapped");
        equal(other, a.inventory.get(99), "swapped back");
        equal(3, Client.u8(a.sendFor(273, slotItem(273, 77, 3704, 100)), 0), "move too far");
        equal(3, Client.u8(a.sendFor(273, slotItem(273, 77, 3704, 77)), 0), "move to itself");
        equal(3, Client.u8(a.sendFor(273, slotItem(273, 50, 3704, 51)), 0), "move nothing");
        checkSync(a);

        testUse(a, b, alice);
        testCoupon(a, b);
        testExpiry(a, b, alice);
        testPersistence(channel, a, alice);
        testConcurrency(channel, a, alice);
        testRandom(a);

        byte[] clock = a.sendFor(186, request(186));
        equal(8, clock.length - 2, "clock size");
        check(Math.abs(Client.i32(clock, 0) - System.currentTimeMillis() / 1000) < 5, "clock");
    }

    private static void testGiftBox(Client b, Player bob) throws Exception {
        EndianWriter page = request(258);
        page.writeShort(1);
        byte[] p = b.sendFor(258, page);
        equal(1, Client.u16(p, 1), "page");
        equal(1, Client.u8(p, 3), "gifts on the last page");
        equal(4 + 44, p.length - 2, "gift page size");
        int gift = Client.i32(p, 4);
        equal("Alice", new String(p, 2 + 4 + 5, 5), "sender");
        equal(3704, Client.u16(p, 4 + 25), "gift item");
        equal(1, Client.u16(p, 4 + 27), "gift quantity");
        equal(LocalDateTime.now().getYear() % 100, Client.u8(p, 4 + 30), "gift year");
        page = request(258);
        page.writeShort(0);
        equal(4 + 5 * 44, b.sendFor(258, page).length - 2, "full page size");
        page = request(258);
        page.writeShort(0xFFFF);
        equal(4, b.sendFor(258, page).length - 2, "page out of range");

        EndianWriter receive = request(259);
        receive.writeShort(0);
        receive.writeInt(gift);
        List<byte[]> packets = b.send(receive);
        equal(0, Client.u8(find(packets, 258), 3), "page after receiving its only gift");
        equal(1, b.inventory.size(), "received");
        equal(8, Client.u8(b.sendFor(259, receive), 0), "received twice");
        equal(1L, number("select count(*) from cash_items where player_id = " + bob.getId()), "one item");
        receive = request(259);
        receive.writeShort(0);
        receive.writeInt((int) number("select max(id) from cash_gifts"));
        b.send(receive);
        equal(4L, number("select count(*) from cash_gifts"), "gifts left");
    }

    /** since the last request */
    private static long alerts(Client c) {
        synchronized (c) {
            return c.received.stream().filter(b -> Client.opcode(b) == 257).peek(b -> equal(2, b.length, "alert size")).count();
        }
    }

    /**
     * item ids in the gift box, newest first
     */
    private static String gifts(Client c) throws Exception {
        EndianWriter page = request(258);
        page.writeShort(0);
        byte[] p = c.sendFor(258, page);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Client.u8(p, 3); i++) {
            sb.append(Client.u16(p, 4 + i * 44 + 25)).append('x').append(Client.u16(p, 4 + i * 44 + 27)).append('/').append(Client.u8(p, 4 + i * 44 + 29)).append(' ');
        }
        return sb.toString().trim();
    }

    private static void waitForAlerts(Client c, int count) throws Exception {
        for (int i = 0; i < 100 && alerts(c) < count; i++) Thread.sleep(20);
        Thread.sleep(100); // there must not be more
        equal((long) count, alerts(c), "alerts");
    }

    private static EndianWriter stone(int slot, int place, int map) {
        EndianWriter w = slotItem(268, slot, 4124, place);
        w.writeShort(map);
        return w;
    }

    private static void testGuardianStone(Client c, Player carl) throws Exception {
        int slot = c.slotOf(4124), map = carl.getMapId();
        carl.recalculate();
        equal(8, Client.u8(c.sendFor(268, stone(slot, 0, map)), 0), "alive");
        carl.setHp(0);
        carl.setMp(0);
        carl.getLocation().set(222, 111);
        equal(3, Client.u8(c.sendFor(268, stone(slot, 2, map)), 0), "unknown place");
        equal(8, Client.u8(c.sendFor(268, stone(slot + 50, 0, map)), 0), "empty slot");
        equal(0, carl.getHp(), "still dead");
        check(c.inventory.containsKey(slot), "not used up");

        List<byte[]> packets = c.send(stone(slot, 0, map));
        equal(268, Client.opcode(packets.get(0)), "the item comes first");
        equal(0, Client.u8(packets.get(0), 0), "used");
        check(!c.inventory.containsKey(slot), "used up");
        byte[] revive = find(packets, 52);
        equal("0 2 " + map + " 222 111 " + carl.getMaxHp(), Client.u8(revive, 0) + " " + Client.u8(revive, 1) + " " + Client.u16(revive, 2) + " "
                + Client.u16(revive, 6) + " " + Client.u16(revive, 8) + " " + Client.u16(revive, 10), "same place");
        byte[] hpMp = find(packets, 58);
        equal(carl.getMaxHp() + " " + carl.getMaxMp(), Client.u16(hpMp, 0) + " " + Client.u16(hpMp, 2), "full HP and MP");
        equal(carl.getMaxHp() + " " + carl.getMaxMp(), carl.getHp() + " " + carl.getMp(), "server HP and MP");
        checkSync(c);

        command(c, "cashitem", "4124", "2");
        carl.getUser().getChannel().getMap(304).addEntity(carl);
        int town = carl.getMap().getTemplate().townID;
        check(town != 0 && town != 304, "not a town");
        carl.setHp(0);
        c.send(stone(c.slotOf(4124), 1, 304));
        equal(town, carl.getMapId(), "town");
        equal(carl.getMaxHp(), carl.getHp(), "alive in town");
        check(c.inventory.get(c.slotOf(4124)).startsWith("4124x1/"), "one left");
        checkSync(c);
    }

    private static void testTickets(Client c, Player carl) throws Exception {
        long exp = carl.getExp();
        c.received.clear();
        com.izarooni.wkem.feature.PlayerGains.gainHuntingExp(carl, 101);
        equal(exp + 151, carl.getExp(), "150%");
        byte[] p = find(c.received, 50);
        equal("151 50", Client.i32(p, 2) + " " + Client.u16(p, 10), "shown");
        com.izarooni.wkem.feature.PlayerGains.gainExp(carl, 100);
        equal(exp + 251, carl.getExp(), "not for quests");
        command(c, "cashitem", "3708", "1", "1");
        com.izarooni.wkem.feature.PlayerGains.gainHuntingExp(carl, 100);
        equal(exp + 421, carl.getExp(), "both tickets");
        var storage = carl.getStorage().get(StorageType.Cash);
        carl.getStorage().put(StorageType.Cash, new CashStorage(StorageType.Cash, List.of(new CashItem((short) 4256, 1, (byte) 1, CashItem.now() - 86401))));
        equal(0, ExpTickets.getBonus(carl), "expired");
        carl.getStorage().put(StorageType.Cash, storage);
    }

    private static void testLevelGifts(Channel channel) throws Exception {
        sql("insert into users values (default, 'three', 'password'), (default, 'four', 'password')");
        sql("insert into players (account_id, username, hair, eyes, gender, job, level) values (3, 'Carl', 1, 25, 1, 1, 4), (4, 'Dora', 1, 25, 2, 2, 31)");
        Client c = login(channel, "three", "Carl");
        Player carl = c.user.getPlayer();
        waitForAlerts(c, 0);
        equal("", gifts(c), "nothing at level 4");
        command(c, "level", "5");
        waitForAlerts(c, 1);
        equal("4124x1/0", gifts(c), "level 5");
        command(c, "level", "9");
        waitForAlerts(c, 0);
        command(c, "level", "10");
        waitForAlerts(c, 1);
        equal("4256x1/1 4124x1/0", gifts(c), "level 10");
        command(c, "level", "1");
        command(c, "level", "29");
        waitForAlerts(c, 0);
        equal("4256x1/1 4124x1/0", gifts(c), "only once per level");
        com.izarooni.wkem.feature.PlayerGains.gainExp(carl, com.izarooni.wkem.feature.jobs.ExpTable.getRequired(29));
        waitForAlerts(c, 1);
        equal("4061x1/0 4256x1/1 4124x1/0", gifts(c), "level 30 by exp");

        for (int i = 3; i > 0; i--) {
            EndianWriter receive = request(259);
            receive.writeShort(0);
            receive.writeInt((int) number("select max(id) from cash_gifts where player_id = " + carl.getId()));
            c.send(receive);
        }
        equal("", gifts(c), "all received");
        equal(3, c.inventory.size(), "in the cash inventory");
        testTickets(c, carl);
        command(c, "cash", "1"); // creates the account's balance
        testGuardianStone(c, carl);

        // one that is already past two of the levels, with all of it at once
        Client d = login(channel, "four", "Dora");
        waitForAlerts(d, 1);
        equal("4061x1/0 4256x1/1 4124x1/0", gifts(d), "gifts for earlier levels");
        Player dora = d.user.getPlayer();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 8; i++) threads.add(new Thread(() -> LevelGifts.update(dora, false)));
        threads.forEach(Thread::start);
        for (Thread t : threads) t.join();
        waitForAlerts(d, 0);
        LevelGifts.update(dora, true);
        waitForAlerts(d, 1);
        equal(3L, number("select count(*) from cash_gifts where player_id = " + dora.getId()), "no duplicates");
        sql("delete from cash_gifts where player_id = " + dora.getId());
        LevelGifts.update(dora, true);
        waitForAlerts(d, 1);
    }

    private static void testUse(Client a, Client b, Player alice) throws Exception {
        // the client can't speak for someone else
        b.received.clear();
        int slot = a.slotOf(3704);
        a.send(megaphone(slot, 3704, "Alice : hello %s"));
        byte[] shout = find(b.received, 270);
        equal(0, Client.u8(shout, 0), "server megaphone");
        String text = "Alice : hello %s";
        equal(text.length(), Client.u8(shout, 1), "length");
        equal(text, new String(shout, 4, shout.length - 4), "text");
        check(!a.inventory.containsKey(slot), "megaphone is used up");
        checkSync(a);
        command(a, "cashitem", "3703", "3");
        slot = a.slotOf(3703);
        a.send(megaphone(slot, 3703, "Bob : fake"));
        shout = find(b.received, 270);
        check(new String(shout, 4, shout.length - 4).equals(text), "first shout is still first");
        shout = b.received.get(b.received.size() - 1);
        equal("Alice : Bob : fake", new String(shout, 4, shout.length - 4), "spoofed name");
        a.send(megaphone(slot, 3703, "x".repeat(255)));
        shout = b.received.get(b.received.size() - 1);
        check(Client.u8(shout, 1) <= 196, "long shout");
        equal(3, Client.u8(a.sendFor(268, megaphone(slot, 3703, "Alice : ")), 0), "empty shout");
        EndianWriter lie = slotItem(268, slot, 3703);
        lie.write(200);
        equal(3, Client.u8(a.sendFor(268, lie), 0), "wrong length");
        check(a.inventory.get(slot).startsWith("3703x1/"), "one megaphone left");
        checkSync(a);

        // chest
        slot = a.slotOf(6095);
        byte[] opened = a.sendFor(268, slotItem(268, slot, 6095));
        equal(1, Client.u8(opened, 1), "one slot changes");
        equal(slot, Client.u8(opened, 2), "the chest's slot");
        int reward = Client.u16(opened, 3);
        check(CashCatalogue.get((short) 6095).rewards.stream().anyMatch(r -> r.itemID == reward), "reward");
        checkSync(a);

        // package
        slot = a.slotOf(5872);
        int size = a.inventory.size();
        equal(17, Client.u8(a.sendFor(268, slotItem(268, slot, 5872)), 0), "a package isn't opened by 268");
        a.send(slotItem(264, slot, 5872));
        equal(size + 3, a.inventory.size(), "package became 4 items");
        checkSync(a);
        equal(8, Client.u8(a.sendFor(264, slotItem(264, slot, 5872)), 0), "opened twice");
        check(CashShop.giveItem(alice, (short) 5872, 1, (byte) 0), "another package");
        while (CashShop.giveItem(alice, (short) 3702, 1, (byte) 0)) ;
        equal(100, a.inventory.size(), "full");
        equal(1, Client.u8(a.sendFor(264, slotItem(264, a.slotOf(5872), 5872)), 0), "no space for the package");
        checkSync(a);

        // unknown use doesn't take the item
        slot = a.slotOf(3702);
        equal(17, Client.u8(a.sendFor(268, slotItem(268, slot, 3702)), 0), "teleport stone");
        check(!CashShop.takeItem(alice, (byte) slot, (short) 3702, 2), "take too many");
        check(!CashShop.takeItem(alice, (byte) slot, (short) 3702, -1), "take a negative number");
        check(CashShop.takeItem(alice, (byte) slot, (short) 3702, 1), "take");
        checkSync(a);
        equal("ok", command(a, "itemmall"), "command");
        check(CashShop.isInside(alice), "inside by command");
        equal(1, Client.u8(a.sendFor(255, buy(0, 3704, 1, 0, 3704, 1, 0)), 0), "no space to buy two");
        command(a, "itemmall");
        sql("delete from cash_items where item_id = 3702");
        a.send(request(263));
        checkSync(a);
    }

    private static void testCoupon(Client a, Client b) throws Exception {
        equal("ok", command(a, "coupon", "AAAA-0000-bbbb-1111", "0", "500", "1"), "make coupon");
        equal("ok", command(a, "coupon", "AAAA-0000-bbbb-2222", "3704", "2", "5"), "make item coupon");
        check(!command(a, "coupon", "AAAA", "0", "500").equals("ok"), "bad code");
        EndianWriter w = request(314);
        w.writeAsciiString("AAAA-0000-bbbb-1111", 20);
        int before = a.balance;
        byte[] reply = a.sendFor(314, w);
        equal(7, reply.length - 2, "coupon size");
        equal(0, Client.i32(reply, 0), "coupon ok");
        equal(1, Client.u8(reply, 4), "coupon type");
        equal(500, Client.u16(reply, 5), "coupon amount");
        equal(before + 500, a.balance, "coupon balance");
        equal(-208, Client.i32(a.sendFor(314, w), 0), "coupon used by this account");
        equal(-203, Client.i32(b.sendFor(314, w), 0), "coupon used up");
        w = request(314);
        w.writeAsciiString("AAAA-0000-bbbb-2222", 20);
        reply = a.sendFor(314, w);
        equal(0, Client.u8(reply, 4), "item coupon");
        equal(3704, Client.u16(reply, 5), "coupon item");
        w = request(314);
        w.writeAsciiString("AAAA-0000-bbbb-3333", 20);
        equal(-200, Client.i32(a.sendFor(314, w), 0), "unknown coupon");
        checkSync(a);
    }

    private static void testExpiry(Client a, Client b, Player alice) throws Exception {
        check(CashShop.giveItem(alice, (short) 4256, 1, (byte) 7), "3 hour ticket");
        a.send(slotItem(262, 1, MENS_HAT, 90));
        a.send(slotItem(261, 90, MENS_HAT, 1));
        sql("update cash_items set duration = 5, start_time = start_time - 1801 where equipped = true and slot = 1");
        sql("update cash_items set start_time = start_time - 3 * 3600 - 1 where item_id = 4256");
        // the server's view is still of the old times, as if they passed
        try (Connection con = Trunk.getConnection()) {
            Player fresh = new Player();
            fresh.setId(alice.getId());
            Features.load(con, fresh);
            check(fresh.getStorage().get(StorageType.EquippedCash).getItems().isEmpty(), "expired hat isn't loaded");
        }
        b.received.clear();
        a.received.clear();
        CashShop.execute(alice, t -> 0);
        find(a.received, 266);
        find(a.received, 267);
        equal(0, Client.u16(find(b.received, 47), 2 + 40 + 2), "others see the hat go");
        check(a.equipped.isEmpty(), "hat is gone");
        checkSync(a);
    }

    private static void testPersistence(Channel channel, Client a, Player alice) throws Exception {
        command(a, "cashitem", "" + MENS_HAT);
        a.send(slotItem(261, a.slotOf(MENS_HAT), MENS_HAT, 1));
        try (Connection con = Trunk.getConnection()) {
            con.setAutoCommit(false);
            alice.save(con);
        }
        equal(0L, number("select count(*) from storage where item_id = " + MENS_HAT), "cash equips stay out of the storage table");
        Client again = login(channel, "one", "Alice");
        equal(a.inventory, again.inventory, "inventory after relog");
        equal(a.equipped, again.equipped, "equips after relog");
        byte[] info = find(login(channel, "one", "Alice").login, 25);
        // [0043F890] 4 bytes before the struct; equips are 40 + 220 bytes, then the cash equips
        int at = 4 + 2 + 20 + 3 + 4 + 4 + 4 + 2 + 3 + 8 + 260;
        equal(MENS_HAT, Client.u16(info, at + 2), "own info shows the cash hat");
        channel.getPlayers().put(alice.getId(), alice);
        channel.getMap(alice.getMapId()).getPlayers().put(alice.getId(), alice);
    }

    /**
     * Two sessions of one account and several threads must not duplicate anything
     */
    private static void testConcurrency(Channel channel, Client a, Player alice) throws Exception {
        sql("delete from cash_items where equipped = false");
        sql("update cash_accounts set balance = 1000 where account_id = 1");
        Client twin = login(channel, "one", "Alice");
        CashShop.enter(alice);
        CashShop.enter(twin.user.getPlayer());
        int price = CashCatalogue.get((short) 3704).findOption(1, 0).price;
        ExecutorService threads = Executors.newFixedThreadPool(8);
        List<Future<?>> all = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            Client c = i % 2 == 0 ? a : twin;
            all.add(threads.submit(() -> {
                c.handler.messageReceived(c, new EndianReader(buy(0, 3704, 1, 0).array()));
                return null;
            }));
        }
        for (Future<?> f : all) f.get();
        long bought = number("select count(*) from cash_items where item_id = 3704 and player_id = " + alice.getId());
        equal((long) Math.min(80, 1000 / price), bought, "as many as the balance allows");
        equal(1000 - bought * price, number("select balance from cash_accounts where account_id = 1"), "balance left");

        // one gift, many receivers
        command(a, "cashgift", "6095", "1");
        long gift = number("select max(id) from cash_gifts");
        all.clear();
        for (int i = 0; i < 40; i++) {
            Client c = i % 2 == 0 ? a : twin;
            all.add(threads.submit(() -> {
                EndianWriter w = request(259);
                w.writeShort(0);
                w.writeInt((int) gift);
                c.handler.messageReceived(c, new EndianReader(w.array()));
                return null;
            }));
        }
        for (Future<?> f : all) f.get();
        equal(1L, number("select count(*) from cash_items where item_id = 6095"), "one chest from one gift");

        // one chest, many openers
        all.clear();
        long before = number("select count(*) from cash_items where equipped = false and player_id = " + alice.getId());
        long slot = number("select slot from cash_items where item_id = 6095");
        for (int i = 0; i < 40; i++) {
            Client c = i % 2 == 0 ? a : twin;
            all.add(threads.submit(() -> {
                c.handler.messageReceived(c, new EndianReader(slotItem(268, (int) slot, 6095).array()));
                return null;
            }));
        }
        for (Future<?> f : all) f.get();
        threads.shutdown();
        equal(before, number("select count(*) from cash_items where equipped = false and player_id = " + alice.getId()), "one reward from one chest");
        equal(0L, number("select count(*) from cash_items where item_id = 6095"), "the chest is gone");
        CashShop.leave(alice);
        a.send(request(263));
        checkSync(a);
    }

    /**
     * Random and invalid requests must never make the client's view differ from the database
     */
    private static void testRandom(Client a) throws Exception {
        command(a, "cash", "100000");
        Random rng = new Random(7);
        int[] items = {MENS_HAT, WOMENS_HAT, 5040, 3704, 5872, 6095, 5078, 4256, 5271};
        long total = 0;
        for (int i = 0; i < 3000; i++) {
            Player p = a.user.getPlayer();
            int slot = rng.nextInt(110) - 5;
            CharSequence shown = a.inventory.get(slot);
            int item = shown == null ? items[rng.nextInt(items.length)] : Integer.parseInt(shown.toString().split("x")[0]);
            int equipSlot = (int) ItemFactory.getBaseItem((short) item).slotNo;
            switch (rng.nextInt(7)) {
                case 0:
                    command(a, "cashitem", "" + items[rng.nextInt(items.length)], "1", "" + rng.nextInt(5));
                    break;
                case 1:
                case 2:
                    a.send(slotItem(261, slot, item, equipSlot));
                    break;
                case 3: {
                    int e = rng.nextInt(20);
                    String on = a.equipped.get(e);
                    a.send(slotItem(262, e, on == null ? item : Integer.parseInt(on.split("x")[0]), rng.nextInt(256)));
                    break;
                }
                case 4:
                    a.send(slotItem(273, slot, item, rng.nextInt(110) - 5));
                    break;
                case 5:
                    a.send(slotItem(264, slot, item));
                    break;
                case 6:
                    if (item == 6095) a.send(slotItem(268, slot, item));
                    break;
            }
            if (i % 50 == 0) checkSync(a);
            if (a.inventory.size() > 90) {
                sql("delete from cash_items where equipped = false and slot > 20");
                a.send(request(263));
            }
            total += a.inventory.size();
        }
        checkSync(a);
        System.out.println("random: average inventory " + total / 3000 + ", equipped " + a.equipped);
    }
}
