import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.shops.*;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Needs a {@link PlayerGains} which implements takeItem and puts items in the Equip and Item storages
 */
public class ShopsTest {

    private static final int Potions = 11, Weapons = 9, Armors = 10, Teleport = 442, Cooking = 298;
    private static final short Potion = 380, Arrow = 305, WoodenClub = 70;

    static class TestUser extends User {
        final List<byte[]> sent = new ArrayList<>();

        TestUser() {
            super(new DummySession());
        }

        @Override
        public synchronized WriteFuture sendPacket(EndianWriter packet) {
            sent.add(packet.array());
            return null;
        }

        byte[] last(int opcode) {
            for (int i = sent.size() - 1; i >= 0; i--) {
                byte[] b = sent.get(i);
                if (((b[0] & 0xFF) | (b[1] & 0xFF) << 8) == opcode) return b;
            }
            throw new AssertionError("nothing sent with opcode " + opcode);
        }
    }

    private static int checks;

    private static void eq(String what, Object expected, Object actual) {
        checks++;
        if (!expected.equals(actual)) {
            throw new AssertionError(what + ": expected " + expected + " but was " + actual);
        }
    }

    private static TestUser enter(int mapID, int zed) {
        TestUser user = new TestUser();
        Player player = new Player();
        player.setUser(user);
        player.setZed(zed);
        player.setMap(new Map(mapID));
        user.setPlayer(player);
        return user;
    }

    /**
     * @return the response body, starting with the result code
     */
    private static EndianReader handle(TestUser user, PacketOperations op, EndianWriter body) throws Exception {
        PacketRequest request = PacketOperations.handlerOf(op.Id).getDeclaredConstructor().newInstance();
        request.setUser(user);
        user.sent.clear();
        if (request.process(new EndianReader(body.array()))) request.run();
        EndianReader r = new EndianReader(user.last(op.Id));
        r.skip(2);
        return r;
    }

    private static EndianReader buy(TestUser user, int npc, int index, int item, int quantity) throws Exception {
        EndianWriter w = new EndianWriter();
        w.writeShort(npc);
        w.writeShort(index);
        w.writeShort(item);
        w.writeShort(quantity);
        w.writeShort(999);
        eq("buy request size", 10, w.length()); // [0051C7E0]
        return handle(user, PacketOperations.NPC_Buy_Item, w);
    }

    private static EndianReader sell(TestUser user, int npc, int[]... lines) throws Exception {
        EndianWriter w = new EndianWriter();
        w.writeShort(npc);
        w.write(lines.length);
        for (int[] line : lines) {
            w.write(line[0]);
            w.write(line[1]);
            w.writeShort(line[2]);
            w.writeShort(line[3]);
        }
        w.writeShort(999);
        return handle(user, PacketOperations.NPC_Sell_Item, w);
    }

    private static Item find(Player p, StorageType type, int id) {
        return p.getStorage().get(type).findItem(i -> i.getId() == id).findFirst()
                .orElseThrow(() -> new AssertionError("no item " + id + " in " + type));
    }

    private static void data() {
        eq("potion shop size", 12, ShopFactory.getShop(Potions).size());
        ShopItem arrows = ShopFactory.getShop(Potions).get(1);
        eq("arrow id", (int) Arrow, arrows.id);
        eq("arrow bundle", 1000, arrows.bundle);
        eq("arrow price", 400, arrows.price);
        eq("arrow max quantity", 1, arrows.getMaxQuantity());
        eq("weapon max quantity", 1, ShopFactory.getShop(Weapons).get(0).getMaxQuantity());
        eq("potion max quantity", 100, ShopFactory.getShop(Potions).get(6).getMaxQuantity());
        eq("teleport npc is no shop", 0, ShopFactory.getShop(Teleport).size());
        eq("teleport destinations", 316, ShopFactory.getStock(Teleport).get(0).id);
        eq("teleport level", 5, ShopFactory.getStock(Teleport).get(0).levelRequirement);
        eq("cooking npc is no shop", 0, ShopFactory.getShop(Cooking).size());

        eq("arrow is not sellable", false, ShopFactory.isSellable(ItemFactory.getBaseItem(Arrow)));
        eq("potion is sellable", true, ShopFactory.isSellable(ItemFactory.getBaseItem(Potion)));

        int shops = 0, lines = 0;
        for (int npc = 0; npc < 1000; npc++) {
            if (NpcFactory.getNpc(npc) == null) continue;
            List<ShopItem> shop = ShopFactory.getShop(npc);
            if (!shop.isEmpty()) shops++;
            for (ShopItem i : shop) {
                lines++;
                eq("known item " + i, true, ItemFactory.getBaseItem((short) i.id) != null);
                eq("bundle and price of " + i, true, i.bundle > 0 && i.price > 0 && i.getMaxQuantity() > 0);
                eq("no level requirement on " + i, 0, i.levelRequirement);
                eq("no profit from " + i, true,
                        ShopFactory.getSellPrice(ItemFactory.getBaseItem((short) i.id)) * i.bundle <= i.price);
            }
        }
        System.out.println(shops + " shops with " + lines + " lines");
    }

    private static void buying() throws Exception {
        TestUser user = enter(303, 1000);
        Player p = user.getPlayer();

        // equip: type 0
        EndianReader r = buy(user, Weapons, 0, WoodenClub, 1);
        eq("size", 2 + 3 + 16 + 4, r.length());
        eq("result", (byte) 0, r.readByte());
        eq("type", (byte) 0, r.readByte());
        eq("slots", (byte) 1, r.readByte());
        Item club = find(p, StorageType.Equip, WoodenClub);
        eq("slot", club.getInventorySlot(), r.readByte());
        eq("item", WoodenClub, r.readShort());
        eq("quantity", (short) 1, r.readShort());
        eq("options", true, Arrays.equals(new byte[11], r.read(11)));
        eq("money", 900, r.readInt());
        eq("server money", 900, p.getZed());

        // item bag: type 1, more than one, and a second purchase on the same stack
        for (int total = 5; total <= 10; total += 5) {
            r = buy(user, Potions, 6, Potion, 5);
            eq("result", (byte) 0, r.readByte());
            eq("type", (byte) 1, r.readByte());
            eq("slots", (byte) 1, r.readByte());
            r.readByte();
            eq("item", Potion, r.readShort());
            eq("quantity is the content of the slot", (short) total, r.readShort());
            r.skip(11);
            eq("money", 900 - total * 20, r.readInt());
            eq("end", 0, r.available());
        }
        // bundle
        r = buy(user, Potions, 1, Arrow, 1);
        eq("result", (byte) 0, r.readByte());
        eq("arrows", 1000, PlayerGains.countItem(p, Arrow));
        eq("money", 300, p.getZed());

        // refusals must change nothing and are one byte
        Object[][] refused = {
                {"unaffordable", Potions, 4, 3944, 1, 2},
                {"other item than the index", Potions, 6, 383, 1, 3},
                {"index out of range", Potions, 12, 380, 1, 3},
                {"index as a negative", Potions, 0xFFFF, 380, 1, 3},
                {"nothing", Potions, 6, 380, 0, 3},
                {"too many", Potions, 6, 380, 101, 3},
                {"quantity as a negative", Potions, 6, 380, 0xFFFF, 3},
                {"two of an equip", Weapons, 0, 70, 2, 3},
                {"npc of another map", 95, 0, 2239, 1, 4},
                {"teleport npc", Teleport, 0, 316, 1, 4},
                {"cooking npc", Cooking, 0, 4483, 1, 4},
                {"unknown npc", 60000, 0, 380, 1, 4},
        };
        for (Object[] c : refused) {
            r = buy(user, (int) c[1], (int) c[2], (int) c[3], (int) c[4]);
            eq((String) c[0], ((Integer) c[5]).byteValue(), r.readByte());
            eq("body size of " + c[0], 0, r.available());
            eq("money after " + c[0], 300, p.getZed());
        }

        // full bag
        p.setZed(1000000);
        int bought = 0;
        do {
            int before = p.getZed();
            r = buy(user, Weapons, 0, WoodenClub, 1);
            byte result = r.readByte();
            if (result != 0) {
                eq("full bag", (byte) 1, result);
                eq("money with a full bag", before, p.getZed());
                break;
            }
        } while (++bought < 200);
        eq("bag filled up", true, bought < 200);

        // no map
        p.setMap(null);
        eq("no map", (byte) 4, buy(user, Potions, 6, Potion, 1).readByte());
        p.setMap(new Map(303));
    }

    private static void selling() throws Exception {
        TestUser user = enter(303, 0);
        Player p = user.getPlayer();
        PlayerGains.giveItem(p, Potion, 30);
        PlayerGains.giveItem(p, WoodenClub, 1);
        PlayerGains.giveItem(p, WoodenClub, 1);
        PlayerGains.giveItem(p, Arrow, 10);
        p.setZed(0);
        int potions = find(p, StorageType.Item, Potion).getInventorySlot();
        int arrows = find(p, StorageType.Item, Arrow).getInventorySlot();
        int[] clubs = p.getStorage().get(StorageType.Equip).findItem(i -> i.getId() == WoodenClub)
                .mapToInt(Item::getInventorySlot).toArray();
        eq("clubs", 2, clubs.length);

        Object[][] refused = {
                {"empty slot", new int[][]{{0, 19, 70, 1}}, 5},
                {"other item in the slot", new int[][]{{1, potions, 383, 1}}, 5},
                {"more than owned", new int[][]{{1, potions, 380, 31}}, 5},
                {"nothing", new int[][]{{1, potions, 380, 0}}, 3},
                {"same slot twice", new int[][]{{1, potions, 380, 20}, {1, potions, 380, 20}}, 3},
                {"unknown bag", new int[][]{{2, potions, 380, 1}}, 3},
                {"unsellable", new int[][]{{1, arrows, 305, 1}}, 3},
                {"one bad line refuses all", new int[][]{{1, potions, 380, 1}, {0, 19, 70, 1}}, 5},
        };
        for (Object[] c : refused) {
            EndianReader r = sell(user, Weapons, (int[][]) c[1]);
            eq((String) c[0], ((Integer) c[2]).byteValue(), r.readByte());
            eq("body size of " + c[0], 0, r.available());
            eq("money after " + c[0], 0, p.getZed());
            eq("potions after " + c[0], 30, PlayerGains.countItem(p, Potion));
        }
        eq("npc of another map", (byte) 4, sell(user, 95, new int[]{1, potions, 380, 1}).readByte());
        eq("teleport npc", (byte) 4, sell(user, Teleport, new int[]{1, potions, 380, 1}).readByte());

        // both bags in one request, both of the same equip
        EndianReader r = sell(user, Weapons, new int[]{1, potions, 380, 10}, new int[]{0, clubs[1], 70, 1}, new int[]{0, clubs[0], 70, 1});
        eq("size", 2 + 5, r.length());
        eq("result", (byte) 0, r.readByte());
        int expected = 10 * 10 + 2; // price of baseitemdata: potion 10, club 1
        eq("money", expected, r.readInt());
        eq("server money", expected, p.getZed());
        eq("potions", 20, PlayerGains.countItem(p, Potion));
        eq("clubs", 0, PlayerGains.countItem(p, WoodenClub));

        // of two equal ids the one in the chosen slot is sold
        PlayerGains.giveItem(p, WoodenClub, 1);
        PlayerGains.giveItem(p, WoodenClub, 1);
        Item[] two = p.getStorage().get(StorageType.Equip).findItem(i -> i.getId() == WoodenClub).toArray(Item[]::new);
        for (Item sold : two) {
            if (sold.getInventorySlot() == 0) continue;
            eq("sell the second", (byte) 0, sell(user, Weapons, new int[]{0, sold.getInventorySlot(), 70, 1}).readByte());
            eq("the other stays", (byte) 0, find(p, StorageType.Equip, WoodenClub).getInventorySlot());
            EndianReader slot = new EndianReader(user.last(PacketOperations.Update_Inventory_Slot.Id));
            eq("slot update size", 2 + 6, slot.length()); // [004C4C30]
            eq("slot update tab", 0, slot.readByte(2));
            eq("slot update slot", (int) sold.getInventorySlot(), slot.readByte(3));
            eq("slot is empty", 0, slot.readByte(4) | slot.readByte(5) | slot.readByte(6) | slot.readByte(7));
        }

        // money cap
        p.setZed(Integer.MAX_VALUE);
        eq("too rich", (byte) 3, sell(user, Weapons, new int[]{1, potions, 380, 1}).readByte());
        eq("potions", 20, PlayerGains.countItem(p, Potion));

        // an equip whose listed price is above the shop price
        eq("capped price", 52900, ShopFactory.getSellPrice(ItemFactory.getBaseItem((short) 2134)));

        // truncated and oversized requests are dropped
        for (int count : new int[]{0, 5, 11, 255}) {
            PacketRequest q = new ShopSellRequest();
            q.setUser(user);
            EndianWriter w = new EndianWriter();
            w.writeShort(Weapons);
            w.write(count);
            w.skip(count == 11 ? 68 : 8);
            eq("count " + count, false, q.process(new EndianReader(w.array())));
        }
    }

    private static void concurrency() throws Exception {
        TestUser user = enter(303, 100);
        Player p = user.getPlayer();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        for (int i = 0; i < 400; i++) pool.submit(() -> ShopBuyRequest.buy(p, Potions, 6, Potion, 1));
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.SECONDS);
        eq("5 potions for 100 zed", 5, PlayerGains.countItem(p, Potion));
        eq("money", 0, p.getZed());

        int slot = find(p, StorageType.Item, Potion).getInventorySlot();
        ExecutorService pool2 = Executors.newFixedThreadPool(8);
        for (int i = 0; i < 400; i++) {
            pool2.submit(() -> ShopSellRequest.sell(p, Weapons, Arrays.asList(new ShopSellRequest.Line(1, slot, Potion, 5))));
        }
        pool2.shutdown();
        pool2.awaitTermination(30, TimeUnit.SECONDS);
        eq("sold once", 50, p.getZed());
        eq("potions", 0, PlayerGains.countItem(p, Potion));
    }

    public static void main(String[] args) throws Exception {
        DataReader.createCache();
        new ShopsFeature().init();
        data();
        buying();
        selling();
        concurrency();
        System.out.println("OK, " + checks + " checks");
    }
}
