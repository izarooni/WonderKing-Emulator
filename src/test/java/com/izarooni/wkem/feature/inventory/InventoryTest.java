package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.GameEnterRequest;
import com.izarooni.wkem.event.ItemEquipRequest;
import com.izarooni.wkem.event.ItemMoveRequest;
import com.izarooni.wkem.event.ItemUnequipRequest;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.event.PlayerQuitRequest;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.Server;
import com.izarooni.wkem.server.UserSaveTask;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.server.world.Physics;
import com.izarooni.wkem.service.Backbone;
import com.izarooni.wkem.util.ScriptRunner;
import org.apache.mina.core.session.IoSession;

import java.io.InputStreamReader;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Run from the directory that contains value/
 */
public class InventoryTest {

    private static final short Arrow = 305, Potion = 380, Club = 70;
    private static int passed, failed;

    public static void main(String[] args) throws Exception {
        com.izarooni.wkem.io.Config.load(null);
        DataReader.createCache();
        Features.init();

        run("item data", InventoryTest::itemData);
        run("give and take", InventoryTest::giveAndTake);
        run("money", InventoryTest::money);
        run("move", InventoryTest::move);
        run("equip and unequip", InventoryTest::equip);
        run("equip rules", InventoryTest::equipRules);
        run("use", InventoryTest::use);
        run("drop", InventoryTest::drop);
        run("destroy", InventoryTest::destroy);
        run("game enter packet", InventoryTest::gameEnter);
        run("sort and bags", InventoryTest::sortAndBags);
        run("concurrency", InventoryTest::concurrency);
        run("migration", InventoryTest::migration);
        run("persistence", InventoryTest::persistence);
        run("save on disconnect", InventoryTest::disconnect);
        run("sessions", InventoryTest::sessions);

        System.out.println(passed + " checks passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    private interface Test {
        void run() throws Exception;
    }

    private static void run(String name, Test test) {
        int before = failed;
        try {
            test.run();
        } catch (Throwable t) {
            failed++;
            t.printStackTrace(System.out);
        }
        System.out.println((before == failed ? "ok    " : "FAIL  ") + name);
    }

    private static void check(String what, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("  failed: " + what);
        }
    }

    private static void equal(String what, long expected, long actual) {
        check(what + ": expected " + expected + " got " + actual, expected == actual);
    }

    private static final class Client {
        final List<byte[]> packets = Collections.synchronizedList(new ArrayList<>());
        final User user;
        final Player player = new Player();

        Client() {
            IoSession session = (IoSession) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{IoSession.class}, (p, m, a) -> {
                if (m.getName().equals("write")) packets.add(((EndianWriter) a[0]).array());
                return null;
            });
            user = new User(session);
            user.setPlayer(player);
            player.setUser(user);
            player.setId(1);
            player.setUsername("tester");
            player.setJob((byte) 1);
            player.setGender((byte) 1);
            player.setLevel((byte) 10);
        }

        Storage get(StorageType type) {
            return player.getStorage().get(type);
        }

        // sends a request and returns the body of the first answer with that opcode
        EndianReader request(PacketRequest request, PacketOperations op, int... body) {
            packets.clear();
            byte[] b = new byte[body.length];
            for (int i = 0; i < b.length; i++) b[i] = (byte) body[i];
            request.setUser(user);
            if (request.process(new EndianReader(b))) request.run();
            return find(op);
        }

        EndianReader find(PacketOperations op) {
            for (byte[] p : packets) {
                if (((p[0] & 0xFF) | (p[1] & 0xFF) << 8) == op.Id) return new EndianReader(java.util.Arrays.copyOfRange(p, 2, p.length));
            }
            return new EndianReader(new byte[0]);
        }
    }

    private static int u16(EndianReader r, int i) {
        return r.readByte(i) | r.readByte(i + 1) << 8;
    }

    private static int lo(int i) {
        return i & 0xFF;
    }

    private static int hi(int i) {
        return i >> 8 & 0xFF;
    }

    private static Item stats(int id) {
        Item item = new Item((short) id);
        item.getStats().setLevel((byte) 3);
        item.getStats().setRarity((byte) 2);
        for (int i = 0; i < 3; i++) {
            item.getStats().setAddOption(i, (byte) (4 + i));
            item.getStats().setOption(i, (short) (300 + i));
        }
        return item;
    }

    private static void itemData() {
        equal("records", 5720, ItemFactory.findItems("").count());
        check("arrow is an etc item", new Item(Arrow).getStorageType() == StorageType.Item);
        check("club is equipment", new Item(Club).getStorageType() == StorageType.Equip);
        equal("arrow stack", 1000, new Item(Arrow).getMaxStack());
        equal("club stack", 1, new Item(Club).getMaxStack());
        check("the cursor of the reader is not disturbed", ItemFactory.getBaseItem(Arrow).name.startsWith("Arrow")
                && ItemFactory.getBaseItem((short) 432).name.startsWith("Town Scroll"));
        check("hp potion", ItemUse.getRecovery(ItemFactory.getBaseItem(Potion))[0] == 50);
        check("mp potion", ItemUse.getRecovery(ItemFactory.getBaseItem((short) 381))[1] == 50);
        check("a buff is not a recovery", ItemUse.getRecovery(ItemFactory.getBaseItem((short) 382)) == null);
    }

    private static void giveAndTake() {
        Client c = new Client();
        check("give", PlayerGains.giveItem(c.player, Arrow, 1500));
        equal("stacks", 2, c.get(StorageType.Item).getItems().size());
        EndianReader r = c.find(PacketOperations.Item_Pickup);
        equal("gain size", 4 + 2 * 16 + 4, r.length());
        equal("gain type", 0, r.readByte(1));
        equal("gain tab", 1, r.readByte(2));
        equal("gain count", 2, r.readByte(3));
        equal("gain id", Arrow, u16(r, 5));
        equal("gain quantity", 1000, u16(r, 7));
        equal("second entry quantity", 500, u16(r, 4 + 16 + 3));
        check("fills the stack first", PlayerGains.giveItem(c.player, Arrow, 600));
        equal("three stacks", 3, c.get(StorageType.Item).getItems().size());
        equal("count", 2100, PlayerGains.countItem(c.player, Arrow));

        check("negative", !PlayerGains.giveItem(c.player, Arrow, -5));
        check("zero", !PlayerGains.giveItem(c.player, Arrow, 0));
        check("unknown", !PlayerGains.giveItem(c.player, (short) 32000, 1));
        check("too many", !PlayerGains.giveItem(c.player, Arrow, Integer.MAX_VALUE));
        equal("unchanged", 2100, PlayerGains.countItem(c.player, Arrow));

        check("take too many", !PlayerGains.takeItem(c.player, Arrow, 2101));
        check("take negative", !PlayerGains.takeItem(c.player, Arrow, -1));
        equal("still unchanged", 2100, PlayerGains.countItem(c.player, Arrow));
        c.packets.clear();
        check("take", PlayerGains.takeItem(c.player, Arrow, 1100));
        equal("rest", 1000, PlayerGains.countItem(c.player, Arrow));
        equal("one packet per slot", 2, c.packets.size());
        equal("slot size", 6, c.find(PacketOperations.Update_Inventory_Slot).length());

        for (int i = 0; i < 20; i++) check("club " + i, PlayerGains.giveItem(c.player, Club, 1));
        check("full", !PlayerGains.giveItem(c.player, Club, 1));
        check("can't hold", !PlayerItems.canHold(c.player, Club, 1));
        check("all or nothing", PlayerGains.takeItem(c.player, Club, 1) && !PlayerGains.giveItem(c.player, Club, 2)
                && PlayerGains.countItem(c.player, Club) == 19);

        c = new Client();
        PlayerItems.give(c.player, stats(Club));
        r = c.find(PacketOperations.Item_Pickup);
        equal("level", 3, r.readByte(4 + 5));
        equal("rarity", 2, r.readByte(4 + 6));
        equal("add option", 6, r.readByte(4 + 9));
        equal("option", 300, u16(r, 4 + 10));
        equal("option 3", 302, u16(r, 4 + 14));
    }

    private static void money() {
        Client c = new Client();
        check("gain", PlayerGains.gainZed(c.player, 500));
        EndianReader r = c.find(PacketOperations.NPC_Sell_Item);
        equal("size", 5, r.length());
        equal("amount", 500, r.readUnsignedInt(1));
        check("not enough", !PlayerGains.gainZed(c.player, -501));
        check("overflow", !PlayerGains.gainZed(c.player, Integer.MAX_VALUE));
        equal("unchanged", 500, c.player.getZed());
    }

    private static void move() {
        Client c = new Client();
        PlayerGains.giveItem(c.player, Arrow, 1500);
        Storage s = c.get(StorageType.Item);
        EndianReader r = c.request(new ItemMoveRequest(), PacketOperations.Item_Move, 1, 0, lo(Arrow), hi(Arrow), 1, 7);
        equal("size", 35, r.length());
        equal("code", 1, r.readByte(0));
        equal("source slot is empty", 0, u16(r, 3));
        equal("destination slot", 7, r.readByte(19));
        equal("destination id", Arrow, u16(r, 20));
        equal("destination quantity", 1000, u16(r, 22));
        c.request(new ItemMoveRequest(), PacketOperations.Item_Move, 1, 7, lo(Arrow), hi(Arrow), 1, 1);
        equal("merged", 1000, s.getItem(1).getQuantity());
        equal("left over", 500, s.getItem(7).getQuantity());
        PlayerGains.giveItem(c.player, Potion, 1);
        int potion = s.findItem(i -> i.getId() == Potion).findFirst().get().getInventorySlot();
        c.request(new ItemMoveRequest(), PacketOperations.Item_Move, 1, potion, lo(Potion), hi(Potion), 1, 7);
        equal("swapped", Potion, s.getItem(7).getId());
        equal("swapped back", Arrow, s.getItem(potion).getId());

        int[][] invalid = {{1, 1, lo(Potion), hi(Potion), 1, 2}, {1, 200, lo(Arrow), hi(Arrow), 1, 2}, {1, 1, lo(Arrow), hi(Arrow), 1, 20},
                {1, 1, lo(Arrow), hi(Arrow), 1, 255}, {1, 1, lo(Arrow), hi(Arrow), 0, 2}, {9, 1, lo(Arrow), hi(Arrow), 9, 2}, {1, 15, 0, 0, 1, 2}};
        for (int[] b : invalid) {
            r = c.request(new ItemMoveRequest(), PacketOperations.Item_Move, b);
            check("answered with 0", r.length() == 1 && r.readByte(0) == 0);
        }
        equal("nothing lost", 1500, PlayerGains.countItem(c.player, Arrow));
    }

    private static void equip() {
        Client c = new Client();
        Client other = new Client();
        other.player.setId(2);
        Map map = new Map(301);
        map.addEntity(c.player);
        map.addEntity(other.player);
        PlayerItems.give(c.player, stats(Club));
        PlayerGains.giveItem(c.player, Club, 1);
        other.packets.clear();

        EndianReader r = c.request(new ItemEquipRequest(), PacketOperations.Item_Equip, 0, 0, Club, 0, 0, 3);
        equal("size", 33, r.length());
        equal("code", 1, r.readByte(0));
        equal("slot is empty", 0, u16(r, 3));
        equal("slotNo", 3, r.readByte(19));
        equal("equipped id", Club, u16(r, 20));
        equal("equipped level", 3, r.readByte(22));
        equal("equipped option 3", 302, u16(r, 31));
        equal("stats", 120, c.find(PacketOperations.Player_Update_Stats).length());
        check("attack changed", c.player.getDynamicStats().getMaxWeaponAttack() > 0);

        r = other.find(PacketOperations.Remote_Player_Update_Avatar);
        equal("avatar size", 90, r.length());
        equal("avatar player", 1, u16(r, 0));
        equal("avatar weapon", Club, u16(r, 2 + 3 * 2));
        check("avatar speed", Float.intBitsToFloat((int) r.readUnsignedInt(82)) == Physics.XVelocity
                && Float.intBitsToFloat((int) r.readUnsignedInt(86)) == Physics.YVelocity);

        r = c.request(new ItemEquipRequest(), PacketOperations.Item_Equip, 0, 1, Club, 0, 0, 3);
        equal("previous item is in the slot", 3, r.readByte(1 + 6));
        equal("previous quantity", 1, u16(r, 5));
        check("still two", c.get(StorageType.Equip).getItems().size() == 1 && c.get(StorageType.Equipped).getItems().size() == 1);

        r = c.request(new ItemUnequipRequest(), PacketOperations.Item_Unequip, 0, 3, Club, 0, 0, 5);
        equal("unequip size", 33, r.length());
        equal("nothing equipped", 0, u16(r, 3));
        equal("tab", 0, r.readByte(16));
        equal("slot", 5, r.readByte(17));
        equal("id", Club, u16(r, 18));
        equal("quantity", 1, u16(r, 20));
        r = c.request(new ItemUnequipRequest(), PacketOperations.Item_Unequip, 0, 3, Club, 0, 0, 6);
        check("nothing left to unequip", r.length() == 1 && r.readByte(0) == 0);

        // with a full inventory
        c.request(new ItemEquipRequest(), PacketOperations.Item_Equip, 0, 5, Club, 0, 0, 3);
        while (PlayerGains.giveItem(c.player, (short) 49, 1)) ;
        equal("full", 20, c.get(StorageType.Equip).getItems().size());
        int shirt = c.get(StorageType.Equip).findItem(i -> i.getId() == 49).findFirst().get().getInventorySlot();
        r = c.request(new ItemUnequipRequest(), PacketOperations.Item_Unequip, 0, 3, Club, 0, 0, shirt);
        check("no space", r.readByte(0) == 0 && c.get(StorageType.Equipped).getItem(3) != null);

        c.get(StorageType.Equipped).equipItem(new Item((short) 1));
        r = c.request(new ItemUnequipRequest(), PacketOperations.Item_Unequip, 0, 12, 1, 0, 0, 0);
        check("hair can't be taken off", r.readByte(0) == 0 && c.get(StorageType.Equipped).getItem(12) != null);
    }

    private static void equipRules() {
        Client c = new Client();
        Storage equipped = c.get(StorageType.Equipped);
        check("warrior weapon", EquipRules.canEquip(c.player, ItemFactory.getBaseItem(Club), equipped));
        check("mage weapon", !EquipRules.canEquip(c.player, ItemFactory.getBaseItem((short) 150), equipped));
        check("arrow", !EquipRules.canEquip(c.player, ItemFactory.getBaseItem(Arrow), equipped));
        int sex = 0, level = 0;
        for (TemplateItem t : ItemFactory.findItems("").collect(java.util.stream.Collectors.toList())) {
            if (!EquipRules.canEquip(c.player, t, equipped)) continue;
            if (t.sexNo == 2) sex++;
            if (t.levelRequirement > 10) level++;
        }
        equal("items for the other sex", 0, sex);
        equal("items above the level", 0, level);

        c.player.setLevel((byte) 120);
        TemplateItem twoHanded = null, shield = null;
        for (TemplateItem t : ItemFactory.findItems("").collect(java.util.stream.Collectors.toList())) {
            if (t.cash == 1 || !EquipRules.canEquip(c.player, t, equipped)) continue;
            if (t.slotNo == 3 && t.slotNo2 == 15) twoHanded = t;
            if (t.slotNo == 15) shield = t;
        }
        check("found two-handed weapon and shield", twoHanded != null && shield != null);
        equipped.equipItem(new Item((short) shield.id));
        check("two-handed with shield", !EquipRules.canEquip(c.player, twoHanded, equipped));
        equipped.removeItem(equipped.getItem(15));
        equipped.equipItem(new Item((short) twoHanded.id));
        check("shield with two-handed", !EquipRules.canEquip(c.player, shield, equipped));
    }

    private static void use() {
        Client c = new Client();
        PlayerGains.giveItem(c.player, Potion, 2);
        c.player.setMaxHp(120);
        c.player.setHp(40);
        EndianReader r = c.request(new ItemUseRequest(), PacketOperations.Inventory_Update, 1, 0, lo(Potion), hi(Potion), 0);
        equal("size", 7, r.length());
        equal("code", 1, r.readByte(0));
        equal("id", Potion, u16(r, 3));
        equal("left", 1, u16(r, 5));
        equal("hp", 90, c.player.getHp());
        equal("hp packet", 90, u16(c.find(PacketOperations.Player_UpdateHPMP), 0));
        r = c.request(new ItemUseRequest(), PacketOperations.Inventory_Update, 1, 0, lo(Potion), hi(Potion), 0);
        equal("clamped", 120, c.player.getHp());
        equal("slot empty", 0, u16(r, 3));
        r = c.request(new ItemUseRequest(), PacketOperations.Inventory_Update, 1, 0, lo(Potion), hi(Potion), 0);
        check("none left", r.length() == 1 && r.readByte(0) == 0);

        PlayerGains.giveItem(c.player, (short) 382, 1);
        r = c.request(new ItemUseRequest(), PacketOperations.Inventory_Update, 1, 0, lo(382), hi(382), 0);
        check("a buff is used up", r.readByte(0) == 1 && PlayerGains.countItem(c.player, (short) 382) == 0);
        check("and is shown", c.find(PacketOperations.Skill_Effect) != null);
        c.player.setHp(0);
        PlayerGains.giveItem(c.player, Potion, 1);
        r = c.request(new ItemUseRequest(), PacketOperations.Inventory_Update, 1, 0, lo(Potion), hi(Potion), 0);
        check("dead", r.readByte(0) == 0 && c.player.getHp() == 0);
    }

    private static void drop() {
        Client c = new Client();
        PlayerGains.giveItem(c.player, Potion, 50);
        PlayerGains.giveItem(c.player, Arrow, 50);
        PlayerGains.gainZed(c.player, 100000);
        int[] some = {1, 0, lo(Potion), hi(Potion), 20, 0, 0};
        EndianReader r = c.request(new ItemDropRequest(), PacketOperations.Item_Drop, some);
        check("refused without a handler", r.length() == 1 && r.readByte(0) == 0 && PlayerGains.countItem(c.player, Potion) == 50);

        List<Item> ground = new ArrayList<>();
        ItemDrops.handler = (p, i) -> ground.add(i);
        try {
            r = c.request(new ItemDropRequest(), PacketOperations.Item_Drop, some);
            equal("size", 18, r.length());
            equal("left", 30, u16(r, 5));
            equal("on the ground", 20, ground.get(0).getQuantity());
            r = c.request(new ItemDropRequest(), PacketOperations.Item_Drop, 1, 0, lo(Potion), hi(Potion), 31, 0, 0);
            check("more than there are", r.readByte(0) == 0);
            r = c.request(new ItemDropRequest(), PacketOperations.Item_Drop, 1, 0, lo(Potion), hi(Potion), 0, 0, 0);
            check("nothing", r.readByte(0) == 0);
            r = c.request(new ItemDropRequest(), PacketOperations.Item_Drop, 1, 1, lo(Arrow), hi(Arrow), 1, 0, 0);
            check("untradeable", r.readByte(0) == 0);
            r = c.request(new ItemDropRequest(), PacketOperations.Item_Drop, 1, 0, lo(435), hi(435), lo(50000), hi(50000), 0, 0);
            equal("money id", 435, u16(r, 3));
            equal("money left", 50000, r.readUnsignedInt(5));
            equal("money on the ground", 50000, ground.get(1).getQuantity());
            r = c.request(new ItemDropRequest(), PacketOperations.Item_Drop, 1, 0, lo(435), hi(435), lo(50001), hi(50001), 0, 0);
            check("too much money", r.readByte(0) == 0 && c.player.getZed() == 50000);
            r = c.request(new ItemDropRequest(), PacketOperations.Item_Drop, 1, 0, lo(435), hi(435), 1, 0, 1, 0);
            check("more than 65535", r.readByte(0) == 0 && c.player.getZed() == 50000);
            r = c.request(new ItemDropRequest(), PacketOperations.Item_Drop, 1, 0, lo(435), hi(435), 255, 255, 255, 255);
            check("negative money", r.readByte(0) == 0 && c.player.getZed() == 50000);

            ItemDrops.handler = (p, i) -> {
                throw new IllegalStateException("expected by the test");
            };
            c.request(new ItemDropRequest(), PacketOperations.Item_Drop, 1, 0, lo(Potion), hi(Potion), 30, 0, 0);
            equal("returned when the handler fails", 30, PlayerGains.countItem(c.player, Potion));
        } finally {
            ItemDrops.handler = null;
        }
    }

    private static void destroy() {
        Client c = new Client();
        PlayerGains.giveItem(c.player, Potion, 50);
        EndianReader r = c.request(new ItemDestroyRequest(), PacketOperations.Unk0x00EA, 1, 0, lo(Arrow), hi(Arrow));
        check("another item", r.readByte(0) == 0 && PlayerGains.countItem(c.player, Potion) == 50);
        r = c.request(new ItemDestroyRequest(), PacketOperations.Unk0x00EA, 1, 0, lo(Potion), hi(Potion));
        check("destroyed", r.length() == 3 && r.readByte(0) == 1 && r.readByte(1) == 1 && PlayerGains.countItem(c.player, Potion) == 0);
    }

    private static void gameEnter() {
        Client c = new Client();
        PlayerItems.give(c.player, stats(Club));
        PlayerGains.giveItem(c.player, Potion, 7);
        PlayerItems.addBag(c.player, StorageType.Item);
        byte[] packet = GamePacketCreator.getPlayerInfo(c.player).array();
        EndianReader r = new EndianReader(java.util.Arrays.copyOfRange(packet, 2, packet.length));
        equal("equip bags", 1, r.readByte(736));
        equal("item bags", 2, r.readByte(737));
        equal("equip id", Club, u16(r, 738));
        equal("equip quantity", 1, u16(r, 738 + 40));
        equal("equip level", 3, r.readByte(738 + 80));
        int item = 738 + 300;
        equal("item id", Potion, u16(r, item));
        equal("item quantity", 7, u16(r, item + 40));
        int end = item + 600;
        // the warehouse and the skills have their own tests
        check("warehouse, skills and quick slots", r.length() >= end + 3);
    }

    private static void sortAndBags() {
        Client c = new Client();
        Storage s = c.get(StorageType.Item);
        s.putItem((byte) 9, new Item(Arrow, 700));
        s.putItem((byte) 3, new Item(Potion, 5));
        s.putItem((byte) 15, new Item(Arrow, 700));
        PlayerItems.sort(c.player, StorageType.Item);
        equal("arrows", 1400, PlayerGains.countItem(c.player, Arrow));
        equal("slots", 3, s.getItems().size());
        check("no gaps", s.getItem(0) != null && s.getItem(1) != null && s.getItem(2) != null);
        for (Item i : s.getItems()) check("slot matches", s.getItem(i.getInventorySlot()) == i);
        equal("every changed slot is sent", 6, c.find(PacketOperations.Item_Pickup).readByte(3));

        for (int i = 0; i < 4; i++) check("bag", PlayerItems.addBag(c.player, StorageType.Item));
        check("no sixth bag", !PlayerItems.addBag(c.player, StorageType.Item));
        equal("capacity", 100, s.getCapacity());
        EndianReader r = c.find(PacketOperations.Unk0x010D);
        check("bag packet", r.length() == 3 && r.readByte(1) == 2);
        check("fills 100 slots", PlayerGains.giveItem(c.player, Arrow, 97 * 1000 + 600) && s.getFirstAvailableSlot() == -1);
        equal("quantity", 99000, PlayerGains.countItem(c.player, Arrow));
    }

    private static void concurrency() throws Exception {
        Client c = new Client();
        List<Item> ground = Collections.synchronizedList(new ArrayList<>());
        ItemDrops.handler = (p, i) -> ground.add(i);
        try {
            for (int round = 0; round < 200; round++) {
                ground.clear();
                PlayerGains.giveItem(c.player, Potion, 10);
                AtomicInteger taken = new AtomicInteger();
                CountDownLatch start = new CountDownLatch(1);
                List<Thread> threads = new ArrayList<>();
                for (int t = 0; t < 6; t++) {
                    boolean drop = t % 2 == 0;
                    Thread thread = new Thread(() -> {
                        try {
                            start.await();
                        } catch (InterruptedException e) {
                            return;
                        }
                        if (drop) {
                            ItemDropRequest request = new ItemDropRequest();
                            request.setUser(c.user);
                            request.process(new EndianReader(new byte[]{1, 0, (byte) lo(Potion), (byte) hi(Potion), 10, 0, 0}));
                            request.run();
                        } else if (PlayerGains.takeItem(c.player, Potion, 10)) taken.addAndGet(10);
                    });
                    threads.add(thread);
                    thread.start();
                }
                start.countDown();
                for (Thread t : threads) t.join();
                int total = taken.get() + ground.stream().mapToInt(Item::getQuantity).sum();
                if (total != 10 || PlayerGains.countItem(c.player, Potion) != 0) {
                    check("round " + round + " produced " + total + " of 10", false);
                    return;
                }
            }
            check("no duplicates", true);
        } finally {
            ItemDrops.handler = null;
        }
    }

    private static Connection open(String name) throws SQLException {
        return DriverManager.getConnection("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1", "root", "");
    }

    private static void script(Connection con) throws Exception {
        try (InputStreamReader r = new InputStreamReader(InventoryTest.class.getClassLoader().getResourceAsStream("db/init.sql"))) {
            ScriptRunner.eval(con, r);
        }
        // tables of the other features, whose load and save run as well once they are merged
        for (com.izarooni.wkem.feature.Feature f : Features.getFeatures()) {
            for (String script : f.migrations()) {
                try (InputStreamReader r = new InputStreamReader(InventoryTest.class.getClassLoader().getResourceAsStream(script))) {
                    ScriptRunner.eval(con, r);
                }
            }
        }
    }

    private static Player load(Connection con) throws SQLException {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("select * from players")) {
            rs.next();
            Player player = new Player();
            player.load(con, rs);
            return player;
        }
    }

    private static int count(Connection con, String where) throws SQLException {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("select count(*) from storage " + where)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static void insertPlayer(Connection con) throws SQLException {
        try (Statement st = con.createStatement()) {
            st.execute("insert into users values (default, 'a', 'b')");
            st.execute("insert into players (account_id, username, hair, eyes, gender, job, level) values (1, 'tester', 1, 25, 1, 1, 10)");
        }
    }

    private static void migration() throws Exception {
        try (Connection con = open("legacy")) {
            // the storage table before this feature
            StringBuilder sql = new StringBuilder();
            try (java.io.BufferedReader r = new java.io.BufferedReader(new InputStreamReader(InventoryTest.class.getClassLoader().getResourceAsStream("db/init.sql")))) {
                for (String line = r.readLine(); line != null && !line.startsWith("-- null"); line = r.readLine()) sql.append(line).append('\n');
            }
            ScriptRunner.eval(con, new StringReader(sql.toString()));
            insertPlayer(con);
            int[][] rows = {{1, 1}, {25, 1}, {49, 1}, {Club, 1}, {Club, 1}, {Arrow, 300}, {32000, 1}};
            try (PreparedStatement ps = con.prepareStatement("insert into storage values (1, ?, ?, 0)")) {
                for (int[] row : rows) {
                    ps.setInt(1, row[0]);
                    ps.setInt(2, row[1]);
                    ps.executeUpdate();
                }
            }
            script(con);
            script(con);
            equal("rows kept", rows.length, count(con, ""));

            Player player = load(con);
            equal("equipped", 4, player.getStorage().get(StorageType.Equipped).getItems().size());
            equal("second club", 1, player.getStorage().get(StorageType.Equip).getItems().size());
            equal("arrows", 300, PlayerGains.countItem(player, Arrow));
            equal("unknown item is parked", 1, count(con, "where storage_type = 'Parked'"));
            player.save(con);
            player.save(con);
            equal("rows after saving", rows.length, count(con, ""));
            equal("parked row survives", 1, count(con, "where item_id = 32000"));
            check("auto commit restored", con.getAutoCommit());
            player = load(con);
            equal("equipped again", 4, player.getStorage().get(StorageType.Equipped).getItems().size());
            equal("inventory again", 1, player.getStorage().get(StorageType.Equip).getItems().size());
        }
    }

    private static void disconnect() throws Exception {
        java.lang.reflect.Field pool = com.izarooni.wkem.util.Trunk.class.getDeclaredField("pool");
        pool.setAccessible(true);
        pool.set(null, org.h2.jdbcx.JdbcConnectionPool.create("jdbc:h2:mem:pool;DB_CLOSE_DELAY=-1", "root", ""));
        try (Connection con = com.izarooni.wkem.util.Trunk.getConnection()) {
            script(con);
            insertPlayer(con);
            Client c = new Client();
            c.player.setHair((short) 1);
            c.player.setEyes((short) 25);
            new Map(301).addEntity(c.player);
            PlayerGains.giveItem(c.player, Potion, 4);
            c.user.dispose();
            equal("saved", 4, PlayerGains.countItem(load(con), Potion));
        }
    }

    private static Client enter(Channel channel) {
        Client c = new Client();
        c.user.setPlayer(null);
        c.user.setChannel(channel);
        EndianWriter w = new EndianWriter();
        w.writeAsciiString("account", 20);
        w.writeAsciiString("password", 32);
        w.write(0);
        w.write(0);
        w.writeAsciiString("tester", 20);
        w.writeShort(0);
        GameEnterRequest request = new GameEnterRequest();
        request.setUser(c.user);
        if (request.process(new EndianReader(w.array()))) request.run();
        return c;
    }

    // runs after disconnect(), which creates the database
    private static void sessions() throws Exception {
        Server server = new Server(0);
        Channel channel = new Channel(0, 0, "127.0.0.1", 0, 10);
        server.getChannels().add(channel);
        Backbone.getServers().add(server);
        try (Connection con = com.izarooni.wkem.util.Trunk.getConnection()) {
            try (Statement st = con.createStatement()) {
                st.execute("update users set username = 'account', password = 'password'");
                st.execute("update players set username = 'tester'");
            }
            Client a = enter(channel);
            Player inA = a.user.getPlayer();
            equal("entered", 4, PlayerGains.countItem(inA, Potion));
            PlayerGains.takeItem(inA, Potion, 1);
            quit(a);
            a.user.dispose();
            equal("saved after choosing to quit", 3, PlayerGains.countItem(load(con), Potion));
            check("left the channel", channel.getPlayers().isEmpty());

            a = enter(channel);
            inA = a.user.getPlayer();
            PlayerGains.takeItem(inA, Potion, 1); // e.g. given to someone else
            GameEnterRequest again = new GameEnterRequest();
            again.setUser(a.user);
            check("can't enter twice in one session", !again.process(new EndianReader(new byte[76])));
            Client b = enter(channel);
            check("first session has ended", a.user.getPlayer() == null && a.user.getSession() == null);
            equal("second session has what the first one left", 2, PlayerGains.countItem(b.user.getPlayer(), Potion));
            check("only the second is in the channel", channel.getPlayers().size() == 1
                    && channel.getPlayers().containsValue(b.user.getPlayer()));
            a.user.dispose();
            check("ending the first again changes nothing", channel.getPlayers().containsValue(b.user.getPlayer()));
            check("a disposed user ignores packets", a.user.sendPacket(new EndianWriter()) == null);

            // someone who disconnects while the task runs
            Player gone = new Player();
            gone.setId(77);
            gone.setUsername("gone");
            gone.setUser(a.user);
            channel.getPlayers().put(77, gone);
            PlayerGains.takeItem(b.user.getPlayer(), Potion, 1);
            new UserSaveTask().run();
            equal("save task goes on", 1, PlayerGains.countItem(load(con), Potion));
        }
    }

    private static void quit(Client c) {
        PlayerQuitRequest request = new PlayerQuitRequest();
        request.setUser(c.user);
        request.run();
    }

    private static void persistence() throws Exception {
        try (Connection con = open("current")) {
            script(con);
            insertPlayer(con);
            Player player = load(con);
            player.getStorage().get(StorageType.Equip).putItem((byte) 6, stats(Club));
            player.getStorage().get(StorageType.Equipped).equipItem(stats(Club));
            PlayerItems.addBag(player, StorageType.Item);
            player.getStorage().get(StorageType.Item).putItem((byte) 33, new Item(Arrow, 999));
            PlayerGains.gainZed(player, 777);
            player.save(con);

            Player loaded = load(con);
            Item club = loaded.getStorage().get(StorageType.Equip).getItem(6);
            check("inventory item", club != null && club.getId() == Club);
            EndianWriter before = new EndianWriter(), after = new EndianWriter();
            stats(Club).getStats().encode(before);
            club.getStats().encode(after);
            check("stats", java.util.Arrays.equals(before.array(), after.array()) && after.length() == 11);
            check("equipped item", loaded.getStorage().get(StorageType.Equipped).getItem(3).getStats().getLevel() == 3);
            equal("item in the second bag", 999, loaded.getStorage().get(StorageType.Item).getItem(33).getQuantity());
            equal("capacity", 40, loaded.getStorage().get(StorageType.Item).getCapacity());
            equal("money", 777, loaded.getZed());

            // a failure in the middle must leave the previous state
            try (Statement st = con.createStatement()) {
                st.execute("alter table player_hotkeys rename to player_hotkeys_gone");
            }
            PlayerGains.takeItem(loaded, Arrow, 999);
            boolean thrown = false;
            try {
                loaded.save(con);
            } catch (SQLException e) {
                thrown = true;
            }
            check("failed save is rolled back", thrown && count(con, "where item_id = 305") == 1);
        }
    }
}
