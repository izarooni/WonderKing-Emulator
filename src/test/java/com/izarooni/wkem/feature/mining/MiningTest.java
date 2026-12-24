package com.izarooni.wkem.feature.mining;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * Needs the client's files in the value folder
 */
public class MiningTest {

    private static class TestUser extends User {
        final List<byte[]> sent = new ArrayList<>();

        TestUser() {
            super(new DummySession());
        }

        @Override
        public synchronized WriteFuture sendPacket(EndianWriter packet) {
            sent.add(packet.array());
            return null;
        }

        synchronized List<EndianReader> take(int opcode) {
            List<EndianReader> found = new ArrayList<>();
            for (byte[] b : sent) {
                if (((b[0] & 0xFF) | (b[1] & 0xFF) << 8) != opcode) continue;
                EndianReader r = new EndianReader(b);
                r.skip(2);
                found.add(r);
            }
            sent.removeIf(b -> ((b[0] & 0xFF) | (b[1] & 0xFF) << 8) == opcode);
            return found;
        }
    }

    private static final short Pick = 436;
    private static final long Round = Mining.RoundMillis;
    private static int checks, lastID;

    private static void eq(String what, Object expected, Object actual) {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError(what + ": expected " + expected + " but was " + actual);
    }

    private static TestUser user(Player p) {
        return (TestUser) p.getUser();
    }

    private static Player player(Map map) {
        Player p = new Player();
        p.setId(++lastID);
        p.setUsername("miner" + lastID);
        p.setLevel((byte) 10);
        TestUser user = new TestUser();
        user.setPlayer(p);
        p.setUser(user);
        p.recalculate();
        p.setHp(50);
        map.addEntity(p);
        p.setInGame(true);
        user.sent.clear();
        return p;
    }

    private static void receive(Player p, int opcode, EndianWriter body) throws Exception {
        PacketRequest request = PacketOperations.handlerOf(opcode).getDeclaredConstructor().newInstance();
        request.setUser(p.getUser());
        EndianReader r = new EndianReader(body.array());
        if (request.process(r)) request.run();
        eq("bytes left in " + opcode, 0, r.available());
    }

    private static void start(Player p, int id) throws Exception {
        EndianWriter w = new EndianWriter();
        w.writeShort(id);
        w.writeInt(0x2000);
        receive(p, 343, w);
    }

    private static int items(Player p) {
        return p.getStorage().get(StorageType.Item).getItems().stream().mapToInt(Item::getQuantity).sum();
    }

    public static void main(String[] args) throws Exception {
        DataReader.createCache();
        Features.init();
        requests();
        rounds();
        fullInventory();
        interruptions();
        rates();
        System.out.println("OK, " + checks + " checks");
        System.exit(0); // the periodic tasks are still running
    }

    private static void requests() throws Exception {
        Map mine = new Map(890);
        Player p = player(mine), other = player(mine);
        start(p, p.getId());
        eq("no pickaxe", false, Mining.isMining(p));
        PlayerGains.giveItem(p, Pick, 2);
        start(p, other.getId());
        eq("in the name of someone else", false, Mining.isMining(p) || Mining.isMining(other));
        start(p, p.getId());
        eq("mining", true, Mining.isMining(p));
        for (Player viewer : new Player[]{p, other}) {
            List<EndianReader> l = user(viewer).take(343);
            eq("start packets", 1, l.size());
            eq("size", 6, l.get(0).available());
            eq("who", (short) p.getId(), l.get(0).readShort());
            eq("which pickaxe", 0x2000, l.get(0).readInt());
        }
        receive(p, 344, new EndianWriter());
        eq("stopped", false, Mining.isMining(p));
        for (Player viewer : new Player[]{p, other}) {
            List<EndianReader> l = user(viewer).take(344);
            eq("stop packets", 1, l.size());
            eq("size", 2, l.get(0).available());
            eq("who", (short) p.getId(), l.get(0).readShort());
        }
        Player elsewhere = player(new Map(301));
        PlayerGains.giveItem(elsewhere, Pick, 1);
        start(elsewhere, elsewhere.getId());
        eq("not a mine", false, Mining.isMining(elsewhere));
        p.setHp(0);
        start(p, p.getId());
        eq("dead", false, Mining.isMining(p));
    }

    private static void rounds() {
        Player p = player(new Map(891));
        PlayerGains.giveItem(p, Pick, 3);
        long t = System.currentTimeMillis() + 86400_000; // out of reach of the periodic task
        Mining.start(p, t);
        Mining.update(t + Round - Mining.HeadStart - 1);
        eq("too early", 3, items(p));
        for (int i = 1; i <= 3; i++) {
            user(p).sent.clear();
            int before = items(p);
            Mining.update(t + i * Round - Mining.HeadStart);
            Mining.update(t + i * Round - Mining.HeadStart + 1);
            eq("one pickaxe per round", 3 - i, PlayerGains.countItem(p, Pick));
            List<EndianReader> l = user(p).take(345);
            int shown = 0;
            if (!l.isEmpty()) {
                eq("result packets", 1, l.size());
                shown = l.get(0).readByte();
                eq("size", shown * 2, l.get(0).available());
                eq("between 1 and 3", true, shown >= 1 && shown <= 3);
                while (l.get(0).available() > 0) {
                    short id = l.get(0).readShort();
                    eq("shown item " + id + " is in the inventory", true, PlayerGains.countItem(p, id) > 0);
                }
            }
            eq("everything shown was given", before - 1 + shown, items(p));
        }
        eq("still mining until a round without a pickaxe", true, Mining.isMining(p));
        Mining.update(t + 4 * Round);
        eq("out of pickaxes", false, Mining.isMining(p));
    }

    private static void fullInventory() {
        Player p = player(new Map(890));
        PlayerGains.giveItem(p, Pick, 1);
        p.setZed(77);
        Storage bag = p.getStorage().get(StorageType.Item);
        while (PlayerGains.giveItem(p, (short) 1675, ItemFactory.getBaseItem((short) 1675) == null ? 0 : 1)) checks++;
        int before = items(p);
        for (int i = 0; i < 200 && Mining.isMining(p) | i == 0; i++) { // a round in which nothing is found goes on
            if (PlayerGains.countItem(p, Pick) == 0) break;
            user(p).sent.clear();
            Mining.start(p, 0);
            Mining.update(Round);
        }
        if (PlayerGains.countItem(p, Pick) == 1) {
            eq("nothing changed", before, items(p));
            eq("stopped", false, Mining.isMining(p));
            eq("told", 1, user(p).take(61).size());
            List<EndianReader> l = user(p).take(56);
            eq("client stops", 1, l.size());
            eq("size", 18, l.get(0).available());
            l.get(0).skip(3);
            eq("money", (short) 435, l.get(0).readShort());
            eq("keeps the money", 77, l.get(0).readInt());
        } else System.out.println("full inventory: nothing was found in the only round");
    }

    private static void interruptions() {
        Map mine = new Map(890);
        Runnable[] nothing = {};
        for (int i = 0; i < 3; i++) {
            Player p = player(mine);
            PlayerGains.giveItem(p, Pick, 5);
            Mining.start(p, 0);
            if (i == 0) p.setHp(0);
            if (i == 1) p.setInGame(false);
            if (i == 2) new Map(303).addEntity(p);
            Mining.update(Round);
            eq("ended " + i, false, Mining.isMining(p));
            eq("no pickaxe used " + i, 5, PlayerGains.countItem(p, Pick));
        }
        // starting again starts the time again
        Player p = player(mine);
        PlayerGains.giveItem(p, Pick, 5);
        Mining.start(p, 0);
        Mining.start(p, Round / 2);
        Mining.update(Round);
        eq("restarted", 5, PlayerGains.countItem(p, Pick));
    }

    private static void rates() {
        TreeMap<Integer, Integer> counts = new TreeMap<>();
        int rounds = 3000, none = 0;
        for (int i = 0; i < rounds / 50; i++) {
            Player p = player(new Map(890));
            PlayerGains.giveItem(p, Pick, 50);
            Mining.start(p, 0);
            for (int k = 1; k <= 50; k++) {
                user(p).sent.clear();
                Mining.update(k * Round);
                List<EndianReader> l = user(p).take(345);
                if (l.isEmpty()) none++;
                else for (int n = l.get(0).readByte(); n > 0; n--) counts.merge((int) l.get(0).readShort(), 1, Integer::sum);
            }
        }
        StringBuilder sb = new StringBuilder("per 100 rounds: nothing " + none * 100 / rounds);
        counts.forEach((id, n) -> sb.append(", ").append(ItemFactory.getBaseItem(id.shortValue()).name.trim()).append(' ').append(n * 100 / rounds));
        System.out.println(sb);
        eq("ruby ore is common", true, counts.get(396) > rounds / 2);
        eq("iron is rarer", true, counts.get(391) > 0 && counts.get(391) < rounds / 10);
    }
}
