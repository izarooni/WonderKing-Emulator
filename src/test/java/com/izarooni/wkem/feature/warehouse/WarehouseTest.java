package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.Trunk;
import org.apache.mina.core.future.DefaultWriteFuture;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;
import org.h2.jdbcx.JdbcConnectionPool;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.Random;
import java.util.TreeMap;

/**
 * Plain main, there is no test library. Run from the project directory, needs the value folder; uses an in-memory database.
 */
public class WarehouseTest {

    private static final short Sword = 70; // category 1
    private static final int ItemSlots = 20;
    private static short potion, potion2; // category 3 to 5, stack of 100
    private static JdbcConnectionPool pool;
    private static int checks;

    private static class Session extends DummySession {
        final ArrayDeque<byte[]> sent = new ArrayDeque<>();

        @Override
        public WriteFuture write(Object message) {
            sent.add(((EndianWriter) message).array());
            return new DefaultWriteFuture(this);
        }
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static ByteBuffer body(byte[] packet, PacketOperations op, int size) {
        ByteBuffer b = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);
        check((b.getShort(0) & 0xFFFF) == op.Id, "opcode of " + op + " is " + b.getShort(0));
        check(size < 0 || packet.length == size + 2, op + " body is " + (packet.length - 2) + ", expected " + size);
        return ByteBuffer.wrap(packet, 2, packet.length - 2).slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    private static ByteBuffer send(Player player, int opcode, int... shortsAndBytes) throws Exception {
        // pairs of size, value
        ByteBuffer b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < shortsAndBytes.length; i += 2) {
            int v = shortsAndBytes[i + 1];
            if (shortsAndBytes[i] == 1) b.put((byte) v);
            else if (shortsAndBytes[i] == 2) b.putShort((short) v);
            else b.putInt(v);
        }
        byte[] body = new byte[b.position()];
        b.flip();
        b.get(body);
        Session session = (Session) player.getUser().getSession();
        session.sent.clear();
        PacketRequest request = PacketOperations.handlerOf(opcode).getDeclaredConstructor().newInstance();
        request.setUser(player.getUser());
        if (request.process(new EndianReader(body))) request.run();
        check(!session.sent.isEmpty(), "no answer to " + opcode);
        PacketOperations op = opcode == 101 ? PacketOperations.Warehouse_Add_Item : opcode == 102 ? PacketOperations.Warehouse_Remove_Item
                : opcode == 103 ? PacketOperations.Unk0x0067 : PacketOperations.Warehouse_Move_Item;
        return body(session.sent.removeLast(), op, -1);
    }

    private static ByteBuffer add(Player p, int inventory, int inventorySlot, int id, int quantity, int slot, int npc, int object) throws Exception {
        return send(p, 101, 1, inventory, 1, inventorySlot, 2, id, 2, quantity, 1, slot, 2, npc, 2, object);
    }

    private static ByteBuffer remove(Player p, int slot, int id, int quantity, int inventory, int inventorySlot) throws Exception {
        return send(p, 102, 1, slot, 2, id, 2, quantity, 1, inventory, 1, inventorySlot, 2, 0, 2, 0);
    }

    private static ByteBuffer move(Player p, int source, int id, int destination) throws Exception {
        return send(p, 242, 1, source, 2, id, 1, destination);
    }

    private static ByteBuffer money(Player p, int operation, int amount) throws Exception {
        return send(p, 103, 1, operation, 4, amount, 2, 0, 2, 0);
    }

    private static Player login(int id) throws Exception {
        Player player = new Player();
        try (Connection con = pool.getConnection();
             PreparedStatement ps = con.prepareStatement("select * from players where id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                player.load(con, rs);
            }
        }
        User user = new User(new Session());
        user.setPlayer(player);
        player.setUser(user);
        return player;
    }

    private static void logout(Player player) {
        player.getUser().setPlayer(null);
    }

    private static void save(Player player, boolean fail) throws SQLException {
        try (Connection con = pool.getConnection()) {
            con.setAutoCommit(false);
            if (fail) {
                Connection failing = (Connection) java.lang.reflect.Proxy.newProxyInstance(WarehouseTest.class.getClassLoader(), new Class[]{Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("commit")) throw new SQLException("test");
                    return method.invoke(con, args);
                });
                try {
                    player.getUser().save(failing);
                    check(false, "commit did not fail");
                } catch (SQLException e) {
                    check(e.getMessage().equals("test"), "unexpected " + e);
                    con.rollback();
                }
            } else {
                player.getUser().save(con);
            }
        }
    }

    private static Storage bag(Player p, int inventory) {
        return p.getStorage().get(Warehouse.inventoryOf(inventory));
    }

    private static Warehouse open(Player p) {
        synchronized (PlayerGains.class) {
            return WarehouseFeature.open(p);
        }
    }

    private static TreeMap<Short, Integer> count(Player p) {
        TreeMap<Short, Integer> n = new TreeMap<>();
        for (StorageType t : new StorageType[]{StorageType.Equip, StorageType.Item}) {
            p.getStorage().get(t).forEach(i -> n.merge(i.getId(), i.getQuantity(), Integer::sum));
        }
        open(p).getItems().values().forEach(i -> n.merge(i.getId(), i.getQuantity(), Integer::sum));
        return n;
    }

    private static int sql(String sql) throws SQLException {
        try (Connection con = pool.getConnection(); Statement st = con.createStatement()) {
            if (!st.execute(sql)) return st.getUpdateCount();
            try (ResultSet rs = st.getResultSet()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        pool = JdbcConnectionPool.create("jdbc:h2:mem:warehouse;DB_CLOSE_DELAY=-1", "root", "");
        Field f = Trunk.class.getDeclaredField("pool");
        f.setAccessible(true);
        f.set(null, pool);

        DataReader.createCache();
        try (Connection con = Trunk.getConnection()) {
            Trunk.migrate(con);
            Trunk.migrate(con); // idempotent
        }
        Features.init();
        for (PacketOperations op : new PacketOperations[]{PacketOperations.Warehouse_Add_Item, PacketOperations.Warehouse_Remove_Item, PacketOperations.Unk0x0067, PacketOperations.Warehouse_Move_Item}) {
            check(op.handler != null && PacketOperations.handlerOf(op.Id) == op.handler, "handler of " + op);
        }
        for (short i = 1; i < 6000 && potion2 == 0; i++) {
            ItemRules r = ItemRules.get(i);
            if (r == null || r.getInventory() != StorageType.Item || r.getMaxStack() != 100 || !r.isStorable()) continue;
            if (potion == 0) potion = i;
            else potion2 = i;
        }
        check(ItemRules.get(Sword).getInventory() == StorageType.Equip && ItemRules.get(Sword).getMaxStack() == 1, "sword rules");
        check(!ItemRules.get((short) 250).isStorable(), "recipe book");

        sql("insert into users values (1, 'a', 'a'), (2, 'b', 'b')");
        for (int i = 1; i <= 3; i++)
            sql("insert into players (account_id, id, username, hair, eyes, gender, money) values (" + (i == 3 ? 2 : 1) + ", " + i + ", 'p" + i + "', 1, 1, 1, 1000)");

        gameEnter();
        items();
        money();
        npc();
        failedSave();
        sharing();
        concurrency();
        random();
        deletion();
        System.out.println("OK, " + checks + " checks");
        System.exit(0);
    }

    // reads the packet the way 00446B10 does
    private static void gameEnter() throws Exception {
        Player p = login(1);
        bag(p, 0).putItem((byte) 3, new Item(Sword));
        bag(p, 1).putItem((byte) 5, new Item(potion, 7));
        Warehouse w = open(p);
        check(w != null, "open");
        check(WarehouseFeature.addBag(p), "addBag");
        check(p.getStorage().get(StorageType.Warehouse).getBags() == 2, "bags as the inventory feature reads them");
        check(w.deposit(p, 1, 5, potion, 3, 25), "deposit");
        check(w.depositMoney(p, 600), "deposit money");
        ByteBuffer b = body(GamePacketCreator.getPlayerInfo(p).array(), PacketOperations.Game_Enter, -1);
        check(b.get(0) == 0 && b.get(1) == 1 && b.get(736) == 1 && b.get(737) == 1, "bag counts");
        check(b.getShort(738 + 3 * 2) == Sword && b.getShort(738 + 40 + 3 * 2) == 1, "equip bag");
        check(b.getShort(1038 + 5 * 2) == potion && b.getShort(1038 + 40 + 5 * 2) == 4, "item bag");
        int at = 1338;
        check(b.get(at) == 2, "warehouse bags");
        check(b.getShort(at + 1 + 300 + 5 * 2) == potion && b.getShort(at + 1 + 300 + 40 + 5 * 2) == 3, "warehouse item");
        at += 1 + 600;
        check(b.getInt(at) == 600, "warehouse money");
        check(b.get(at + 4) == 0 && b.get(at + 5) == 0 && b.limit() == at + 6, "skills, hotkeys and end");

        WarehouseFeature.unlockedByDefault = false;
        b = body(GamePacketCreator.getPlayerInfo(p).array(), PacketOperations.Game_Enter, -1);
        check(b.get(1338) == 0 && b.limit() == 1341, "locked");
        check(open(p) == null || open(p) == w, "");
        Player q = login(3);
        check(open(q) == null, "locked character opened it");
        Session s = (Session) q.getUser().getSession();
        WarehouseFeature.unlock(q);
        body(s.sent.poll(), PacketOperations.Unk0x00B0, 0);
        b = body(s.sent.poll(), PacketOperations.Unk0x010D, 3);
        check(b.get(0) == 1 && b.get(1) == 1 && b.get(2) == 1, "bag counts");
        b = body(s.sent.poll(), PacketOperations.Warehouse_Add_Item, 4 + 320);
        check(b.get(0) == 0 && b.get(2) == 0 && b.get(3) == 20 && b.get(4 + 16 * 19) == 19, "bag");
        body(s.sent.poll(), PacketOperations.Unk0x0067, 9);
        check(open(q) != null, "unlocked");
        save(q, false);
        logout(q);
        q = login(3);
        check(open(q) != null, "unlock was saved");
        logout(q);
        WarehouseFeature.unlockedByDefault = true;
        logout(p); // never saved
    }

    private static void items() throws Exception {
        Player p = login(1);
        bag(p, 0).putItem((byte) 0, new Item(Sword));
        bag(p, 0).putItem((byte) 1, new Item((short) 150));
        bag(p, 1).putItem((byte) 2, new Item(potion, 90));
        bag(p, 1).putItem((byte) 3, new Item(potion2, 5));
        bag(p, 1).putItem((byte) 4, new Item((short) 250));
        bag(p, 1).putItem((byte) 5, new Item((short) 1739)); // a set, category 6
        Item sword = Warehouse.findItem(bag(p, 0), 0);
        TreeMap<Short, Integer> before = count(p);

        ByteBuffer b = add(p, 0, 0, Sword, 1, 4, 0, 0);
        check(b.limit() == 36, "101 size " + b.limit());
        check(b.get(0) == 0 && b.get(1) == 0 && b.get(2) == 1 && b.get(3) == 0 && b.getShort(4) == 0 && b.getShort(6) == 0, "inventory side");
        check(b.get(19) == 1 && b.get(20) == 4 && b.getShort(21) == Sword && b.getShort(23) == 1, "warehouse side");
        check(open(p).getItem(4) == sword, "the item object is kept");

        // rejected without a change
        int[][] bad = {
                {0, 0, Sword, 1, 5}, // empty slot
                {0, 1, Sword, 1, 5}, // other item
                {0, 1, 150, 0, 5}, {0, 1, 150, 2, 5}, {0, 1, 150, 65535, 5}, // quantity
                {0, 1, 150, 1, 4}, // occupied
                {0, 1, 150, 1, 20}, {0, 1, 150, 1, 255}, // no such bag
                {2, 1, 150, 1, 5}, {255, 1, 150, 1, 5}, {0, 255, 150, 1, 5}, // no such inventory
                {1, 4, 250, 1, 5}, // recipe book
                {1, 5, 1739, 1, 5}, // could never be withdrawn
                {1, 3, 30000, 1, 5}};
        for (int[] a : bad) {
            b = add(p, a[0], a[1], a[2], a[3], a[4], 0, 0);
            check(b.get(0) == 1, "accepted " + java.util.Arrays.toString(a));
        }
        check(count(p).equals(before), "rejected requests changed something");

        check(add(p, 1, 2, potion, 60, 0, 0, 0).getShort(23) == 60, "partial");
        check(add(p, 1, 2, potion, 30, 0, 0, 0).getShort(23) == 90, "merge");
        check(Warehouse.findItem(bag(p, 1), 2) == null, "slot is empty");
        check(add(p, 1, 3, potion2, 5, 0, 0, 0).get(0) == 1, "different item on top");

        b = remove(p, 0, potion, 40, 1, 7);
        check(b.limit() == 36 && b.get(0) == 0 && b.get(1) == 1 && b.get(3) == 7 && b.getShort(4) == potion && b.getShort(6) == 40
                && b.get(20) == 0 && b.getShort(21) == potion && b.getShort(23) == 50, "102");
        int[][] badRemove = {
                {0, potion, 51, 1, 8}, {0, potion, 0, 1, 8}, {0, potion2, 1, 1, 8}, {9, potion, 1, 1, 8},
                {0, potion, 1, 0, 8}, {4, Sword, 1, 1, 8}, // wrong inventory
                {0, potion, 1, 1, 3}, // occupied by something else
                {0, potion, 1, 1, 20}, {0, potion, 1, 1, 200}, {99, potion, 1, 1, 8}};
        for (int[] a : badRemove) {
            b = remove(p, a[0], a[1], a[2], a[3], a[4]);
            check(b.get(0) == 1, "accepted " + java.util.Arrays.toString(a));
        }
        check(count(p).equals(before), "lost or duplicated");

        b = move(p, 0, potion, 4); // swap
        check(b.limit() == 33 && b.get(0) == 1 && b.get(1) == 0 && b.getShort(2) == Sword && b.getShort(4) == 1
                && b.get(17) == 4 && b.getShort(18) == potion && b.getShort(20) == 50, "242");
        check(add(p, 1, 7, potion, 40, 1, 0, 0).get(0) == 0, "second stack");
        b = move(p, 1, potion, 4);
        check(b.getShort(2) == 0 && b.getShort(4) == 0 && b.getShort(20) == 90, "stacked");
        for (int[] a : new int[][]{{4, potion, 4}, {4, potion2, 5}, {6, potion, 5}, {4, potion, 20}, {200, potion, 4}}) {
            check(move(p, a[0], a[1], a[2]).get(0) == 0, "accepted " + java.util.Arrays.toString(a));
        }
        check(count(p).equals(before), "lost or duplicated by moves");

        // full inventory
        for (int i = 0; i < ItemSlots; i++)
            if (Warehouse.findItem(bag(p, 0), i) == null) bag(p, 0).putItem((byte) i, new Item((short) 150));
        for (int i = 0; i < ItemSlots; i++) check(remove(p, 0, Sword, 1, 0, i).get(0) == 1, "removed into a full inventory");
        check(open(p).getItem(0) == sword, "still there");
        logout(p);
    }

    private static void money() throws Exception {
        Player p = login(1);
        ByteBuffer b = money(p, 1, 400);
        check(b.limit() == 9 && b.get(0) == 0 && b.getInt(1) == 600 && b.getInt(5) == 400, "deposit");
        for (int[] a : new int[][]{{1, 601}, {1, -1}, {1, 0}, {0, -5}, {0, 401}, {0, Integer.MIN_VALUE}, {1, Integer.MIN_VALUE}, {2, 5}}) {
            check(money(p, a[0], a[1]).get(0) == 1, "accepted " + java.util.Arrays.toString(a));
        }
        check(p.getZed() == 600 && open(p).getMoney() == 400, "unchanged");
        b = money(p, 0, 150);
        check(b.getInt(1) == 750 && b.getInt(5) == 250, "withdraw");
        p.setZed(Integer.MAX_VALUE);
        check(money(p, 0, 1).get(0) == 1 && open(p).getMoney() == 250, "overflow of the player");
        check(money(p, 1, Integer.MAX_VALUE).get(0) == 1 && p.getZed() == Integer.MAX_VALUE, "overflow of the warehouse");
        logout(p);
    }

    private static void npc() throws Exception {
        Player p = login(1);
        Map map = null;
        Npc npc = null, other = null;
        StringBuilder maps = new StringBuilder();
        for (int i = 0; i < 1500; i++) {
            if (com.izarooni.wkem.io.MapFactory.get(i) == null) continue;
            Map m = new Map(i);
            if (m.getNpcs() == null) continue;
            Npc found = null, someone = null;
            for (Npc n : m.getNpcs().values()) {
                if (com.izarooni.wkem.io.NpcFactory.getNpc(n.getTemplate().id).unk1 == 8) found = n;
                else someone = n;
            }
            if (found != null) maps.append(' ').append(i).append(":npc").append(found.getTemplate().id);
            if (found != null && someone != null && map == null) {
                map = m;
                npc = found;
                other = someone;
            }
        }
        System.out.println("warehouse npcs:" + maps);
        check(map != null, "no warehouse npc");
        p.setMap(map);
        bag(p, 1).putItem((byte) 0, new Item(potion, 10));
        check(add(p, 1, 0, potion, 1, 0, npc.getTemplate().id, npc.getObjectID()).get(0) == 0, "npc");
        check(add(p, 1, 0, potion, 1, 0, npc.getTemplate().id, 999).get(0) == 1, "npc that isn't there");
        check(add(p, 1, 0, potion, 1, 0, other.getTemplate().id, other.getObjectID()).get(0) == 1, "not a warehouse npc");
        check(add(p, 1, 0, potion, 1, 0, npc.getTemplate().id, other.getObjectID()).get(0) == 1, "mismatch");
        p.setMap(null);
        logout(p);
    }

    private static void failedSave() throws Exception {
        Player p = login(1);
        bag(p, 1).putItem((byte) 0, new Item(potion, 50));
        check(add(p, 1, 0, potion, 20, 3, 0, 0).get(0) == 0, "add");
        check(money(p, 1, 100).get(0) == 0, "money");
        save(p, true);
        check(sql("select count(*) from feature_warehouse where account_id = 1") == 0, "rolled back");
        Player again = login(1);
        check(again.getZed() == 1000 && WarehouseTest.countLoaded(again) == 0, "database is as before");
        check(add(p, 1, 0, potion, 5, 3, 0, 0).get(0) == 0, "add after failure");
        save(p, false);
        check(sql("select quantity from feature_warehouse_item where account_id = 1 and slot = 3") == 25, "saved");
        check(sql("select money from feature_warehouse where account_id = 1") == 100 && sql("select money from players where id = 1") == 900, "money saved");
        check(sql("select sum(quantity) from storage where player_id = 1") == 25, "inventory saved");
        // failed update of an existing row, then success, then an unchanged save
        remove(p, 3, potion, 5, 1, 0);
        save(p, true);
        check(sql("select quantity from feature_warehouse_item where account_id = 1 and slot = 3") == 25, "rolled back");
        save(p, false);
        check(sql("select quantity from feature_warehouse_item where account_id = 1 and slot = 3") == 20, "saved");
        save(p, false);
        remove(p, 3, potion, 1, 1, 0);
        save(p, false);
        check(sql("select quantity from feature_warehouse_item where account_id = 1 and slot = 3") == 19, "saved again");
        logout(p);
        Player q = login(1);
        check(open(q).getItem(3).getQuantity() == 19 && open(q).getMoney() == 100, "loaded");
        logout(q);
    }

    private static int countLoaded(Player p) {
        // without opening it
        ByteBuffer b = body(GamePacketCreator.getPlayerInfo(p).array(), PacketOperations.Game_Enter, -1);
        int n = 0;
        for (int i = 0; i < 20; i++) n += b.getShort(1339 + 40 + i * 2);
        return n;
    }

    private static void sharing() throws Exception {
        Player a = login(1), b = login(2), other = login(3);
        check(open(other).getItems().isEmpty(), "other account");
        check(open(a) != null && open(b) == null, "one character at a time");
        check(remove(a, 3, potion, 19, 1, 1).get(0) == 0, "take");
        check(remove(b, 3, potion, 19, 1, 1).get(0) == 1, "take twice");
        save(a, false);
        save(b, false); // unchanged warehouse, must not fail
        logout(a);
        check(open(b) != null && open(b).getItem(3) == null, "reloaded");
        check(money(b, 0, 60).get(0) == 0, "money of the account");
        save(b, false);
        logout(b);

        // two sessions of the same character; the one with the older inventory must not be able to save
        Player s1 = login(2), s2 = login(2);
        check(money(s1, 0, 10).get(0) == 0, "first session");
        save(s1, false);
        logout(s1);
        check(open(s2) == null, "outdated session opened it");
        try {
            save(s2, false);
            check(false, "outdated session saved");
        } catch (SQLException e) {
            check(e.getMessage().contains("another session"), e.toString());
        }
        logout(s2);
    }

    // saves while another thread moves items; the database must be complete after every commit
    private static void concurrency() throws Exception {
        Player p = login(1);
        p.getStorage().get(StorageType.Item).getItems().toArray();
        bag(p, 1).putItem((byte) 10, new Item(potion2, 100));
        save(p, false);
        Throwable[] error = new Throwable[1];
        boolean[] stop = new boolean[1];
        Thread mover = new Thread(() -> {
            try {
                Random r = new Random(1);
                while (!stop[0]) {
                    int n = 1 + r.nextInt(100);
                    if (r.nextBoolean()) add(p, 1, 10, potion2, n, 10, 0, 0);
                    else remove(p, 10, potion2, n, 1, 10);
                }
            } catch (Throwable t) {
                error[0] = t;
            }
        });
        mover.setDaemon(true);
        mover.start();
        java.util.HashSet<Integer> seen = new java.util.HashSet<>();
        for (int i = 0; i < 300; i++) {
            save(p, i % 7 == 3);
            int n = sql("select (select coalesce(sum(quantity), 0) from feature_warehouse_item where item_id = " + potion2 + ")"
                    + " + (select coalesce(sum(quantity), 0) from storage where item_id = " + potion2 + ")");
            check(n == 100, "database has " + n + " of 100");
            seen.add(sql("select coalesce(sum(quantity), 0) from feature_warehouse_item where item_id = " + potion2));
        }
        stop[0] = true;
        mover.join();
        check(error[0] == null, "" + error[0]);
        check(seen.size() > 10, "items did not move: " + seen);
        logout(p);
    }

    private static void random() throws Exception {
        Player p = login(3);
        Random r = new Random(7);
        short[] ids = {potion, potion2, Sword, 150};
        for (int i = 0; i < 10; i++) {
            bag(p, 1).putItem((byte) i, new Item(ids[i % 2], 1 + r.nextInt(100)));
            bag(p, 0).putItem((byte) i, new Item(ids[2 + i % 2]));
        }
        TreeMap<Short, Integer> before = count(p);
        int accepted = 0;
        for (int i = 0; i < 100000; i++) {
            int id = ids[r.nextInt(4)], n = r.nextInt(110) - 5, slot = r.nextInt(23), inv = r.nextInt(3), invSlot = r.nextInt(23);
            if (r.nextInt(3) == 0) n = 1;
            int op = r.nextInt(3);
            byte result = op == 0 ? add(p, inv, invSlot, id, n, slot, 0, 0).get(0)
                    : op == 1 ? remove(p, slot, id, n, inv, invSlot).get(0) : (byte) (1 - move(p, slot, id, invSlot).get(0));
            if (result == 0) accepted++;
            if (i % 100 == 0) check(count(p).equals(before), "changed after " + i);
        }
        check(count(p).equals(before), "changed");
        check(accepted > 1000, "only " + accepted + " accepted");
        logout(p);
    }

    private static void deletion() throws Exception {
        try (Connection con = pool.getConnection()) {
            sql("delete from players where id = 1");
            WarehouseFeature.onPlayerDeleted(con, 1);
            check(sql("select count(*) from feature_warehouse where account_id = 1") == 1, "another character is left");
            sql("delete from players where id = 2");
            WarehouseFeature.onPlayerDeleted(con, 1);
            check(sql("select count(*) from feature_warehouse where account_id = 1") == 0, "last character");
            check(sql("select count(*) from feature_warehouse_item where account_id = 1") == 0, "items");
        }
        // how UserSaveTask uses savepoints around Player#save, which commits
        try (Connection con = pool.getConnection()) {
            con.setAutoCommit(false);
            Savepoint sp = con.setSavepoint("p");
            con.commit();
            try {
                con.releaseSavepoint(sp);
                System.out.println("releaseSavepoint after commit: ok");
            } catch (SQLException e) {
                System.out.println("releaseSavepoint after commit: " + e.getMessage());
            }
        }
    }
}
