import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.event.PlayerAttackRequest;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.combat.Combat;
import com.izarooni.wkem.feature.combat.MapDrops;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.server.world.Map;
import org.apache.mina.core.future.WriteFuture;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Run from the directory that contains the 'value' folder. No database is used.
 */
public class CombatTest {

    private static class FakeUser extends User {
        final List<byte[]> sent = new ArrayList<>();

        FakeUser() {
            super(null);
        }

        @Override
        public synchronized WriteFuture sendPacket(EndianWriter packet) {
            sent.add(packet.array());
            return null;
        }

        /**
         * packets with this opcode, positioned at the body
         */
        synchronized List<EndianReader> of(int opcode) {
            return sent.stream().filter(b -> (b[0] & 0xFF | (b[1] & 0xFF) << 8) == opcode).map(b -> {
                EndianReader r = new EndianReader(b);
                r.readShort();
                return r;
            }).collect(Collectors.toList());
        }

        synchronized void clear() {
            sent.clear();
        }
    }

    private static int checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static void equal(long expected, long actual, String what) {
        check(expected == actual, what + ": expected " + expected + " but got " + actual);
    }

    private static FakeUser enter(Map map, int id, int x, int y) {
        FakeUser user = new FakeUser();
        Player player = new Player();
        player.setId(id);
        player.setUsername("p" + id);
        player.setJob((byte) 2);
        player.setLevel((byte) 1);
        player.setDex((short) 6);
        player.setVitality((short) 16);
        player.setWisdom((short) 11);
        player.setUser(user);
        user.setPlayer(player);
        player.getStorage().get(StorageType.Equipped).equipItem(new Item((short) 150));
        player.recalculate();
        player.getLocation().set(x, y);
        map.addEntity(player);
        return user;
    }

    private static EndianWriter hit(int type, int target, int damage, int attacker, int skill, int level) {
        EndianWriter w = new EndianWriter();
        w.write(type);
        w.writeShort(target);
        w.writeShort(1);
        w.writeShort(damage);
        w.write(0);
        w.writeShort(attacker);
        w.writeShort(skill);
        w.write(level);
        w.skip(4);
        w.writeInt(0);
        w.writeInt(-1);
        w.writeInt(0);
        return w;
    }

    private static void send(User user, int opcode, EndianWriter body) throws Exception {
        PacketRequest request = PacketOperations.handlerOf(opcode).getDeclaredConstructor().newInstance();
        request.setUser(user);
        if (request.process(new EndianReader(body.array()))) request.run();
    }

    private static EndianWriter shortBody(int v) {
        EndianWriter w = new EndianWriter();
        w.writeShort(v);
        return w;
    }

    private static Npc find(Map map, int template) {
        return map.getNpcs().values().stream().filter(n -> n.getTemplate().id == template).findFirst().get();
    }

    public static void main(String[] args) throws Exception {
        DataReader.createCache();
        Features.init();
        equal(402, PacketOperations.Unk0x0192.Id, "opcode of delayed damage");
        for (int op : new int[]{46, 49, 52, 402}) check(PacketOperations.handlerOf(op) != null, "handler " + op);

        scarecrow();
        rejectedHits();
        knockback();
        loot();
        concurrentKill();
        concurrentPickup();
        playerDeath();
        attackRelay();
        commands();
        criticalLimit();
        System.out.println("passed, " + checks + " checks");
    }

    private static void scarecrow() throws Exception {
        Map map = new Map(301);
        Npc npc = find(map, 20);
        int oid = npc.getObjectID();
        FakeUser a = enter(map, 1, npc.getLocation().getX() - 40, npc.getLocation().getY());
        FakeUser b = enter(map, 2, 100, 0);
        check(oid < 500, "npc id fits the client's array");
        equal(40, npc.getHp(), "scarecrow hp");
        a.clear();
        b.clear();

        EndianWriter body = hit(1, oid, 5, 1, 14, 0);
        equal(29, body.length(), "opcode 46 size");
        send(a, 46, body);
        equal(35, npc.getHp(), "hp after the first hit");
        for (FakeUser u : new FakeUser[]{a, b}) {
            EndianReader r = u.of(64).get(0);
            equal(12, r.length(), "opcode 64 size");
            equal(oid, r.readShort(), "npc id");
            equal(35, r.readInt(), "hp");
            equal(npc.getMp(), r.readInt(), "mp");
        }

        EndianWriter delayed = hit(1, oid, 5, 1, 14, 0);
        delayed.writeInt(300);
        delayed.writeShort(0);
        equal(35, delayed.length(), "opcode 402 size");
        send(a, 402, delayed);
        equal(30, npc.getHp(), "hp after the delayed hit");

        send(a, 46, hit(1, oid, 60000, 1, 14, 0));
        equal(30 - 26, npc.getHp(), "damage limited to 6 * 1.5 * 1.8 + 10");
        check(a.of(43).isEmpty(), "still alive");

        send(a, 46, hit(1, oid, 9, 1, 14, 0));
        check(npc.isDead(), "dead");
        EndianReader gone = b.of(43).get(0);
        equal(4, gone.length(), "opcode 43 size");
        equal(oid, gone.readShort(), "dead npc id");

        long delay = npc.getRespawnTime() - System.currentTimeMillis();
        check(delay > 9000 && delay <= 10000, "respawns after the 10 seconds of the spawn point, got " + delay);
        a.clear();
        send(a, 46, hit(1, oid, 5, 1, 14, 0));
        equal(1, a.of(43).size(), "late hits are answered with the death");
        equal(0, a.of(64).size(), "and don't change hp");
        FakeUser late = enter(map, 3, 100, 0);
        List<Integer> shown = npcsShown(late, 25);
        check(!shown.contains(oid), "dead npcs aren't shown to new players");
        equal(map.getNpcs().size() - 1, shown.size(), "all others are");

        Combat.update(map);
        check(npc.isDead(), "not respawned early");
        java.lang.reflect.Field f = Npc.class.getDeclaredField("respawnTime");
        f.setAccessible(true);
        f.setLong(npc, System.currentTimeMillis());
        a.clear();
        Combat.update(map);
        check(!npc.isDead(), "respawned");
        equal(40, npc.getHp(), "with full hp");
        equal(1, a.of(42).size(), "one appear packet");
        equal(71, a.of(42).get(0).length(), "opcode 42 size");
        equal(oid, npc.getObjectID(), "with the same id");
        java.awt.Rectangle area = npc.getTemplate().area;
        check(npc.getLocation().getX() >= area.x && npc.getLocation().getX() < area.x + area.width, "inside its area");
    }

    /**
     * object ids in step 3 of the packets for entering a map
     */
    private static List<Integer> npcsShown(FakeUser user, int opcode) {
        List<Integer> ids = new ArrayList<>();
        for (EndianReader r : user.of(opcode)) {
            r.readByte();
            if (r.readByte() != 3) continue;
            int count = r.readShort();
            equal(4 + count * 69, r.length() - 2, "size of the npc list");
            for (int i = 0; i < count; i++) {
                r.seek(6 + i * 69);
                ids.add((int) r.readShort());
            }
        }
        return ids;
    }

    /**
     * attack of 6, a critical with 20 more from a passive skill and the best bomb: (6 * 1.5 + 20) * 1.8
     */
    private static void criticalLimit() throws Exception {
        Map map = new Map(301);
        Npc npc = find(map, 20);
        FakeUser a = enter(map, 1, npc.getLocation().getX(), npc.getLocation().getY());
        com.izarooni.wkem.feature.combat.DamageLimit.setSkillLevels((p, skill) -> skill == 3 ? 1 : 0);
        try {
            npc.setHp(1000);
            send(a, 46, hit(1, npc.getObjectID(), 52, 1, 14, 0));
            equal(1000 - 52, npc.getHp(), "the strongest real critical is not cut");
        } finally {
            com.izarooni.wkem.feature.combat.DamageLimit.setSkillLevels(null);
        }
    }

    private static void rejectedHits() throws Exception {
        Map map = new Map(301);
        Npc npc = find(map, 20);
        int oid = npc.getObjectID();
        FakeUser a = enter(map, 1, npc.getLocation().getX(), npc.getLocation().getY());
        send(a, 46, hit(1, oid, 5, 2, 14, 0)); // someone else's id
        send(a, 46, hit(1, oid, 0, 1, 14, 0)); // miss
        send(a, 46, hit(1, 499, 5, 1, 14, 0)); // no such npc
        send(a, 46, hit(1, 65535, 5, 1, 14, 0));
        send(a, 46, hit(1, oid, 5, 1, 9999, 0)); // no such skill
        send(a, 46, hit(1, oid, 5, 1, 14, 5)); // basic attacks have no level
        send(a, 46, hit(1, oid, 5, 1, 343, -1));
        send(a, 46, hit(1, oid, 5, 1, 343, 51));
        send(a, 46, hit(9, oid, 5, 1, 14, 0)); // no such type
        send(a, 46, shortBody(1)); // truncated
        Npc town = map.getNpcs().values().stream().filter(n -> n.getMaxHp() == 0).findFirst().get();
        send(a, 46, hit(1, town.getObjectID(), 5, 1, 14, 0));
        check(!town.isDead(), "town npcs can't die");
        a.getPlayer().getLocation().set(npc.getLocation().getX() + 5000, 0);
        send(a, 46, hit(1, oid, 5, 1, 14, 0)); // too far
        equal(40, npc.getHp(), "nothing got through");
        equal(0, a.of(64).size(), "nothing sent");

        a.getPlayer().getLocation().set(npc.getLocation());
        for (int i = 0; i < 300; i++) send(a, 46, hit(1, 499, 1, 1, 14, 0));
        npc.setHp(1000000);
        for (int i = 0; i < 300; i++) send(a, 46, hit(1, oid, 1, 1, 14, 0));
        check(1000000 - npc.getHp() <= 200, "hits are rate limited");
    }

    /**
     * a map with an npc of this kind
     */
    private static Map mapWith(int template) {
        for (int id = 1; id < 1000; id++) {
            com.izarooni.wkem.io.meta.TemplateMap t = com.izarooni.wkem.io.MapFactory.get(id);
            if (t != null && t.spawnPoints != null && t.spawnPoints.stream().anyMatch(s -> s.id == template)) return new Map(id);
        }
        throw new AssertionError("npc " + template + " is in no map");
    }

    private static EndianWriter push(int target, int damage, int knockback) {
        byte[] body = hit(1, target, damage, 1, 14, 0).array();
        body[3] = (byte) knockback;
        body[4] = (byte) (knockback >> 8);
        EndianWriter w = new EndianWriter();
        w.write(body);
        return w;
    }

    /**
     * the center of the drops of one kill, or null if there are none
     */
    private static Integer kill(FakeUser a, Npc npc, int push) throws Exception {
        npc.setHp(1);
        a.clear();
        send(a, 46, push(npc.getObjectID(), 1, push));
        check(npc.isDead(), "killed");
        int count = 0, sum = 0;
        for (EndianReader r : a.of(44)) {
            r.skip(10);
            sum += r.readShort();
            count++;
        }
        return count == 0 ? null : sum / count;
    }

    private static void near(int expected, int actual, int tolerance, String what) {
        check(Math.abs(expected - actual) <= tolerance, what + ": expected " + expected + " but got " + actual);
    }

    private static void knockback() throws Exception {
        Map map = mapWith(22);
        Npc npc = find(map, 22);
        int middle = (npc.getMinX() + npc.getMaxX()) / 2;
        float y = npc.getLocation().y;
        check(npc.getMaxX() - npc.getMinX() > 200, "room to walk");
        FakeUser a = enter(map, 1, middle, npc.getLocation().getY());

        int drops = 0;
        for (int i = 0; i < 40; i++) {
            npc.respawn();
            npc.setLocation(new com.izarooni.wkem.util.Vector2D(middle, y));
            Integer x = kill(a, npc, 1);
            if (x != null) near(middle - 14, x, 1, "pushed to the left");

            // it began to walk half a second ago
            npc.respawn();
            npc.setLocation(new com.izarooni.wkem.util.Vector2D(middle, y));
            npc.getMotion().walk(npc.getMaxX(), 1, System.currentTimeMillis() - 500);
            x = kill(a, npc, 0);
            if (x == null) continue;
            near(middle + 32, x, 5, "killed while walking");
            drops++;
        }
        check(drops > 5, "drops " + drops);
        npc.respawn();
    }

    private static long totalExp(Player player) {
        long total = player.getExp();
        for (int level = 1; level < player.getLevel(); level++) total += com.izarooni.wkem.feature.jobs.ExpTable.getRequired(level);
        return total;
    }

    private static void loot() throws Exception {
        Map map = mapWith(22);
        Npc npc = find(map, 22);
        FakeUser a = enter(map, 1, npc.getLocation().getX(), npc.getLocation().getY());
        FakeUser b = enter(map, 2, npc.getLocation().getX(), npc.getLocation().getY());
        int kills = 40, items = 0, money = 0;
        AtomicInteger listened = new AtomicInteger();
        Combat.addKillListener((p, n) -> listened.incrementAndGet());
        for (int i = 0; i < kills; i++) {
            a.clear();
            check(Combat.damageNpc(a.getPlayer(), map, npc, 320), "killed");
            for (EndianReader r : a.of(44)) {
                equal(16, r.length(), "opcode 44 size with one drop");
                equal(1, r.readByte(), "count");
                equal(10, r.readByte(), "owner seconds");
                equal(1, r.readShort(), "owner");
                check(r.readShort() < 500, "index");
                int item = r.readShort(), quantity = r.readShort(), x = r.readShort();
                check(x >= npc.getMinX() && x <= npc.getMaxX(), "drop inside the npc's ground");
                equal(npc.getLocation().getY(), r.readShort(), "y");
                if (item == MapDrops.MoneyItem) {
                    money++;
                    check(quantity >= 8 && quantity <= 24, "money " + quantity);
                } else {
                    items++;
                    check(item == 1373 || item == 4434 || item == 1027, "item " + item);
                }
            }
            npc.respawn();
        }
        equal(kills, listened.get(), "kill listeners");
        equal(kills * 7, totalExp(a.getPlayer()), "exp");
        check(items > 20 && money > 1 && money < 30, "drops " + items + " money " + money);
        equal(items + money, map.getDrops().size(), "drops on the ground");

        FakeUser c = enter(map, 3, 0, 0);
        int shown = 0;
        for (EndianReader r : c.of(44)) {
            int count = r.readByte();
            equal(3 + count * 13, r.length(), "opcode 44 size");
            shown += count;
        }
        equal(items + money, shown, "drops shown on entering");

        // pickup
        MapDrops.Drop drop = map.getDrops().spawn(1, 10, MapDrops.MoneyItem, 500, npc.getLocation().getX(), 0);
        send(b, 49, shortBody(drop.index));
        equal(0, b.getPlayer().getZed(), "not the owner");
        a.clear();
        b.clear();
        send(a, 49, shortBody(drop.index));
        send(a, 49, shortBody(drop.index));
        send(a, 49, shortBody(-1));
        equal(500, a.getPlayer().getZed(), "money once");
        for (FakeUser u : new FakeUser[]{a, b}) {
            equal(1, u.of(49).size(), "one pickup packet");
            EndianReader r = u.of(49).get(0);
            equal(12, r.length(), "opcode 49 size");
            equal(0, r.readByte(), "ok");
            equal(1, r.readByte(), "kind");
            equal(1, r.readShort(), "player");
            equal(drop.index, r.readShort(), "index");
            equal(500, r.readInt(), "amount");
        }
        for (int i = 0; i < 600; i++) map.getDrops().spawn(0, 0, (short) 1027, 1, 0, 0);
        equal(500, map.getDrops().size(), "limited to the client's array");
        check(map.getDrops().spawn(0, 0, (short) 1027, 0, 0, 0) == null, "no empty drops");
        check(map.getDrops().spawn(0, 0, (short) 1027, -5, 0, 0) == null, "no negative drops");
    }

    private static void race(int threads, Runnable r) throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> all = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Thread t = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                r.run();
            });
            t.start();
            all.add(t);
        }
        start.countDown();
        for (Thread t : all) t.join();
    }

    private static void concurrentKill() throws Exception {
        Map map = mapWith(22);
        Npc npc = find(map, 22);
        FakeUser a = enter(map, 1, 0, 0);
        for (int i = 1; i <= 200; i++) {
            race(8, () -> Combat.damageNpc(a.getPlayer(), map, npc, 200));
            equal(i * 7, totalExp(a.getPlayer()), "exp once per death");
            npc.respawn();
        }
        equal(200, a.of(43).size(), "one death packet each");
    }

    private static void concurrentPickup() throws Exception {
        Map map = new Map(301);
        FakeUser a = enter(map, 1, 0, 0);
        for (int i = 1; i <= 200; i++) {
            MapDrops.Drop drop = map.getDrops().spawn(0, 0, MapDrops.MoneyItem, 10, 0, 0);
            race(8, () -> map.getDrops().pickup(a.getPlayer(), drop.index));
            equal(i * 10, a.getPlayer().getZed(), "money once per drop");
        }
    }

    private static void playerDeath() throws Exception {
        Channel channel = new Channel(0, 0, "127.0.0.1", 0, 10); // any free port
        Map map = channel.getMap(301);
        Npc npc = find(map, 20);
        FakeUser a = enter(map, 1, npc.getLocation().getX(), npc.getLocation().getY());
        FakeUser b = enter(map, 2, 0, 0);
        send(b, 46, hit(0, 1, 30, npc.getObjectID(), 1, 0));
        equal(50, a.getPlayer().getHp(), "can't hurt others");
        send(a, 46, hit(0, 1, 20, npc.getObjectID(), 1, 0));
        equal(30, a.getPlayer().getHp(), "hurt");
        equal(0, b.of(51).size(), "alive");
        send(a, 46, hit(0, 1, 65535, npc.getObjectID(), 1, 0));
        equal(0, a.getPlayer().getHp(), "dead");
        for (FakeUser u : new FakeUser[]{a, b}) {
            equal(1, u.of(51).size(), "one death packet");
            equal(4, u.of(51).get(0).length(), "opcode 51 size");
            equal(1, u.of(51).get(0).readShort(), "player");
        }
        send(a, 46, hit(1, npc.getObjectID(), 5, 1, 14, 0));
        equal(40, npc.getHp(), "the dead don't attack");

        a.clear();
        b.clear();
        a.setChannel(channel);
        send(a, 52, shortBody(301));
        int full = a.getPlayer().getMaxHp();
        equal(full, a.getPlayer().getHp(), "revived");
        Map town = a.getPlayer().getMap();
        List<EndianReader> r = a.of(52);
        equal(4, r.size(), "four steps");
        EndianReader t = r.get(0);
        equal(0, t.readByte(), "result");
        equal(2, t.readByte(), "step");
        equal(town.getId(), t.readShort(), "map");
        equal(1, t.readShort(), "player");
        equal(a.getPlayer().getLocation().getX(), t.readShort(), "x");
        equal(a.getPlayer().getLocation().getY(), t.readShort(), "y");
        equal(full, t.readShort(), "hp");
        equal(5, r.get(3).array()[3], "last step");
        equal(town.getNpcs().size(), npcsShown(a, 52).size(), "npcs shown again");
        equal(0, a.of(25).size(), "opcode 25 would undo the revival");
        equal(1, b.of(41).size(), "others see the player leave");
        equal(town == map ? 1 : 0, b.of(40).size(), "and come back if it's the same map");

        a.getPlayer().setHp(5);
        send(a, 52, shortBody(301));
        equal(5, a.getPlayer().getHp(), "no free healing");
    }

    private static void attackRelay() throws Exception {
        Map map = new Map(301);
        FakeUser a = enter(map, 1, 0, 0);
        FakeUser b = enter(map, 2, 0, 0);
        EndianWriter w = new EndianWriter();
        w.writeShort(77); // forged player
        w.writeShort(0);
        w.writeShort(3);
        w.writeShort(14);
        w.write(1);
        w.write(1);
        w.writeShort(10);
        w.writeShort(20);
        w.writeShort(150);
        w.writeInt(1);
        PlayerAttackRequest request = new PlayerAttackRequest();
        request.setUser(a);
        check(request.process(new EndianReader(w.array())), "processed");
        request.run();
        EndianReader r = b.of(28).get(0);
        equal(18, r.length(), "opcode 28 size");
        equal(1, r.readShort(), "real player");
        r.skip(12);
        equal(150, r.readShort(), "weapon");
    }

    private static void commands() throws Exception {
        Map map = new Map(301);
        FakeUser a = enter(map, 1, 0, 0);
        for (String[] c : new String[][]{{"npclist"}, {"npchit", "1", "5"}, {"itemdrop", "150"}, {"hurtme", "5"}}) {
            String[] rest = java.util.Arrays.copyOfRange(c, 1, c.length);
            System.out.println(c[0] + " -> " + Commands.getCommands().get(c[0]).handler.run(a.getPlayer(), rest).split("\n")[0]);
        }
        equal(8, a.of(58).get(0).length(), "opcode 58 size");
    }
}
