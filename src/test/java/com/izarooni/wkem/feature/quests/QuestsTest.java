package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.quests.QuestDefinition.Stack;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.Trunk;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.concurrent.CountDownLatch;

/**
 * Needs a {@link PlayerGains} which implements takeItem, see src/test/stubs, and the client's files in the value folder
 */
public class QuestsTest {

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

        synchronized List<EndianReader> all(int opcode) {
            List<EndianReader> found = new ArrayList<>();
            for (byte[] b : sent) {
                if (((b[0] & 0xFF) | (b[1] & 0xFF) << 8) != opcode) continue;
                EndianReader r = new EndianReader(b);
                r.skip(2);
                found.add(r);
            }
            return found;
        }

        // the body of the only packet with this opcode since the last clear
        EndianReader only(int opcode, int bodySize) {
            List<EndianReader> found = all(opcode);
            eq("packets with opcode " + opcode, 1, found.size());
            eq("body size of " + opcode, bodySize, found.get(0).available());
            return found.get(0);
        }
    }

    private static int checks;

    private static void eq(String what, Object expected, Object actual) {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError(what + ": expected " + expected + " but was " + actual);
    }

    private static TestUser user(Player player) {
        return (TestUser) player.getUser();
    }

    private static Player player(QuestDefinition at) {
        Player player = new Player();
        player.setUsername("tester");
        player.setLevel((byte) 100);
        TestUser user = new TestUser();
        user.setPlayer(player);
        player.setUser(user);
        if (at != null) enter(player, at.startMap);
        return player;
    }

    private static void enter(Player player, int mapID) {
        player.recalculate();
        new Map(mapID).addEntity(player);
        user(player).sent.clear();
    }

    private static int objectOf(Player player, int npcID) {
        for (Npc npc : player.getMap().getNpcs().values()) {
            if (npc.getTemplate().id == npcID) return npc.getObjectID();
        }
        throw new AssertionError("npc " + npcID + " is not in map " + player.getMapId());
    }

    /**
     * What ServerHandler does with a packet
     */
    private static void receive(Player player, int opcode, EndianWriter body) throws Exception {
        PacketRequest request = PacketOperations.handlerOf(opcode).getDeclaredConstructor().newInstance();
        request.setUser(player.getUser());
        EndianReader r = new EndianReader(body.array());
        if (request.process(r)) request.run();
        eq("bytes left in " + opcode, 0, r.available());
    }

    private static EndianWriter shorts(int... values) {
        EndianWriter w = new EndianWriter();
        for (int v : values) w.writeShort(v);
        return w;
    }

    private static void accept(Player player, QuestDefinition q, int objectID) throws Exception {
        user(player).sent.clear();
        receive(player, 85, shorts(q.startNpc, q.id, objectID));
    }

    private static void complete(Player player, int npcID, int questID, int choice, int objectID) throws Exception {
        user(player).sent.clear();
        EndianWriter w = shorts(npcID, questID);
        w.write(choice);
        w.writeShort(objectID);
        receive(player, 86, w);
    }

    private static int status(Player player, int opcode) {
        EndianReader r = user(player).only(opcode, opcode == 85 ? 8 : 5);
        r.skip(4);
        return r.readByte();
    }

    private static String text(Stack[] stacks) {
        return Arrays.toString(stacks);
    }

    private static QuestDefinition find(java.util.function.Predicate<QuestDefinition> p) {
        return QuestFactory.getQuests().stream().filter(q -> q.startNpc != QuestFactory.NoNpc && q.prerequisites.length == 0
                && q.requiredItem == 0 && q.job == 0 && spawned(q.startMap, q.startNpc)).filter(p).findFirst().orElseThrow(AssertionError::new);
    }

    private static final java.util.Map<Integer, Set<Integer>> spawns = new HashMap<>();

    private static boolean spawned(int mapID, int npcID) {
        return spawns.computeIfAbsent(mapID, id -> {
            Set<Integer> npcs = new HashSet<>();
            Map map = new Map(id);
            if (map.getNpcs() != null) map.getNpcs().values().forEach(n -> npcs.add(n.getTemplate().id));
            return npcs;
        }).contains(npcID);
    }

    public static void main(String[] args) throws Exception {
        DataReader.createCache();
        Features.init();

        definitions();
        requirements();
        killQuest();
        itemQuest();
        npcClickQuest();
        choiceQuest();
        deliverQuest();
        missionQuest();
        timedQuest();
        npcTalk();
        rewardRollback();
        simultaneous();
        persistence();
        System.out.println(checks + " checks passed");
    }

    private static void definitions() {
        eq("quests", 697, QuestFactory.getQuests().size());

        QuestDefinition q = QuestFactory.get(6);
        eq("start", 62, q.startNpc);
        eq("items", "[5311x15]", text(q.items));
        eq("zed", 4000, q.zed);
        eq("exp", 2050, q.exp);
        eq("ends at the same npc", true, q.completeAt.contains(QuestDefinition.place(q.startMap, 62)));

        q = QuestFactory.get(18);
        eq("items", "[396x5]", text(q.items));
        eq("rewards", "[432x10]", text(q.rewards));
        eq("zed", 5800, q.zed);
        eq("exp", 2350, q.exp);
        eq("end npc", true, q.completeAt.stream().anyMatch(place -> (place & 0xFFFF) == 45));

        eq("swordsman advancement", 1, QuestFactory.get(44).advancement);
        eq("mission", 11, QuestFactory.get(44).mission);
        eq("second advancement", 2, QuestFactory.get(501).advancement);
        eq("job", 5, QuestFactory.get(501).job);
        eq("skill points", 3, QuestFactory.get(489).skillPoints);
        eq("limits only in MissionGiftData", 10, QuestFactory.get(313).time);
        eq("waits", true, QuestFactory.get(313).waits);
        eq("not remote", false, QuestFactory.get(69).remote);

        int missions = 0, startMissing = 0, endMissing = 0, noNpc = 0, badItems = 0, remoteChoice = 0, unknownPre = 0;
        List<Integer> bad = new ArrayList<>(), unreachable = new ArrayList<>();
        for (QuestDefinition d : QuestFactory.getQuests()) {
            eq("start map of " + d, true, d.startMap != 0);
            eq("dialogue to complete " + d, false, d.completeAt.isEmpty());
            for (Stack[] s : new Stack[][]{d.items, d.kills}) for (Stack i : s) eq("count of " + d, true, i.count > 0 && i.count <= 255);
            eq("rewards of " + d, true, d.zed >= 0 && d.exp >= 0);
            if (d.mission != 0) missions++;
            for (Stack[] s : new Stack[][]{d.items, d.rewards, d.choices}) {
                for (Stack i : s) {
                    if (ItemFactory.getBaseItem((short) i.id) == null) {
                        badItems++;
                        bad.add(d.id);
                    }
                }
            }
            if (d.deliverItem != 0 && ItemFactory.getBaseItem((short) d.deliverItem) == null) bad.add(d.id);
            for (int p : d.prerequisites) if (QuestFactory.get(p) == null) unknownPre++;
            if (d.startNpc == QuestFactory.NoNpc) noNpc++;
            else if (!spawned(d.startMap, d.startNpc)) startMissing++;
            boolean end = d.completeAt.stream().anyMatch(place -> (place & 0xFFFF) != QuestFactory.NoNpc && spawned(place >>> 16, place & 0xFFFF));
            if (!end) endMissing++;
            if (!end && !d.remote) unreachable.add(d.id);
            if (!end && d.remote && d.choices.length > 0) remoteChoice++;
        }
        eq("quests with a mission", 25, missions);
        eq("quests without start npc", 37, noNpc);
        System.out.printf("start npc not spawned: %d, end npc not spawned: %d (of these not remote: %s, with a choice: %d), " +
                "invalid items: %d %s, unknown prerequisites: %d%n", startMissing, endMissing, unreachable, remoteChoice, badItems, bad, unknownPre);
        eq("parsed mission", "[12x1, 13x20]", text(QuestFactory.parseKills("12x1, 13 x 20")));
        eq("no mission", 0, QuestFactory.parseKills("none").length);
    }

    private static void requirements() throws Exception {
        QuestDefinition q = find(d -> d.minLevel > 5 && d.deliverItem == 0);
        Player p = player(q);
        int object = objectOf(p, q.startNpc);
        p.setLevel((byte) (q.minLevel - 1));
        accept(p, q, object);
        eq("level too low", 0, status(p, 85));
        p.setLevel((byte) q.minLevel);
        accept(p, q, object + 1000);
        eq("no such object", 0, status(p, 85));
        accept(p, q, 999);
        eq("object unknown to the client but npc is there", 1, status(p, 85));
        accept(p, q, object);
        eq("already active", 0, status(p, 85));

        user(p).sent.clear();
        receive(p, 88, shorts(q.id));
        EndianReader r = user(p).only(88, 3);
        eq("abandon result", (byte) 0, r.readByte());
        eq("abandoned", (short) q.id, r.readShort());
        user(p).sent.clear();
        receive(p, 88, shorts(q.id));
        eq("nothing to abandon", (byte) 1, user(p).only(88, 3).readByte());
        receive(p, 85, shorts(q.startNpc, 60000, object));
        receive(p, 86, new EndianWriter() {{
            write(new byte[]{-1, -1, -1, -1, -1, -1, -1});
        }});

        // from another map
        Player away = player(find(d -> d.startMap != q.startMap));
        accept(away, q, 999);
        eq("wrong map", 0, status(away, 85));

        QuestDefinition next = QuestFactory.getQuests().stream().filter(d -> d.prerequisites.length > 0 && d.job == 0 && d.requiredItem == 0
                && d.deliverItem == 0 && spawned(d.startMap, d.startNpc)).findFirst().get();
        p = player(next);
        accept(p, next, 999);
        eq("prerequisite missing", 0, status(p, 85));
        for (int id : next.prerequisites) {
            QuestProgress.getLog(p).start(id);
            QuestProgress.getLog(p).complete(id);
        }
        accept(p, next, 999);
        eq("prerequisite done", 1, status(p, 85));

        QuestDefinition job = QuestFactory.get(44);
        p = player(null);
        p.setJob((byte) 2);
        for (int id : job.prerequisites) {
            QuestProgress.getLog(p).start(id);
            QuestProgress.getLog(p).complete(id);
        }
        eq("wrong job", false, QuestProgress.isAvailable(p, job));
        p.setJob((byte) 1);
        eq("right job", true, QuestProgress.isAvailable(p, job));

        // more than the client has room for
        p = player(null);
        int accepted = 0;
        for (QuestDefinition d : QuestFactory.getQuests()) {
            if (d.deliverItem == 0 && QuestProgress.accept(p, d, d.startNpc, true)) accepted++;
        }
        eq("active quests", 10, accepted);
        user(p).sent.clear();
        receive(p, 87, new EndianWriter());
        eq("listed", (byte) 10, user(p).only(87, 1 + 10 * 24).readByte());
        user(p).sent.clear();
        QuestProgress.sendState(p);
        eq("state", (short) 10, user(p).only(83, 2 + 10 * 9).readShort());
        eq("marks", (byte) 10, user(p).only(100, 1 + 10 * 4).readByte());
    }

    private static void killQuest() throws Exception {
        QuestDefinition q = find(d -> d.kills.length > 1 && d.items.length == 0 && d.mission == 0 && d.time == 0 && d.deliverItem == 0
                && d.choices.length == 0 && d.remote);
        System.out.println("kill quest " + q + " " + text(q.kills));
        Player p = player(q);
        accept(p, q, objectOf(p, q.startNpc));
        EndianReader r = user(p).only(85, 8);
        eq("npc", (short) q.startNpc, r.readShort());
        eq("quest", (short) q.id, r.readShort());
        eq("status", (byte) 1, r.readByte());
        eq("slot", (byte) 0, r.readByte());
        eq("item", (short) 0, r.readShort());

        complete(p, 999, q.id, 100, 999);
        eq("too early", 0, status(p, 86));

        user(p).sent.clear();
        QuestProgress.onNpcKilled(p, 1);
        eq("kill of something else", 0, user(p).sent.size());
        for (int k = q.kills.length - 1; k >= 0; k--) {
            for (int i = 1; i <= q.kills[k].count + 3; i++) {
                user(p).sent.clear();
                QuestProgress.onNpcKilled(p, q.kills[k].id);
                if (i > q.kills[k].count) {
                    eq("extra kill", 0, user(p).sent.size());
                    continue;
                }
                r = user(p).only(157, 5);
                eq("quest", (short) q.id, r.readShort());
                eq("npc", (short) q.kills[k].id, r.readShort());
                eq("count", i, r.readByte() & 0xFF);
                boolean done = k == 0 && i == q.kills[k].count;
                eq("list only when done", done ? 1 : 0, user(p).all(87).size());
                if (!done) continue;
                r = user(p).only(87, 25);
                eq("quests", (byte) 1, r.readByte());
                eq("quest", (short) q.id, r.readShort());
                eq("completable", (byte) 2, r.readByte());
                r.skip(3 + 8);
                for (Stack kill : q.kills) eq("kills", (byte) kill.count, r.readByte());
                r = user(p).only(100, 5);
                r.skip(1);
                eq("quest", (short) q.id, r.readShort());
                eq("kills done", (byte) 1, r.readByte());
            }
        }

        complete(p, 999, q.id, 100, 999);
        r = user(p).only(86, 5);
        eq("npc", (short) 999, r.readShort());
        eq("quest", (short) q.id, r.readShort());
        eq("status", (byte) 3, r.readByte());
        eq("zed", q.zed, p.getZed());
        eq("exp", (long) q.exp, p.getExp());
        complete(p, 999, q.id, 100, 999);
        eq("twice", 0, status(p, 86));
        eq("zed once", q.zed, p.getZed());
        accept(p, q, objectOf(p, q.startNpc));
        eq("not repeatable", 0, status(p, 85));

        user(p).sent.clear();
        QuestProgress.sendState(p);
        r = user(p).only(83, 11);
        eq("quests", (short) 1, r.readShort());
        eq("complete", (byte) 3, r.readByte());
        eq("quest", (short) q.id, r.readShort());
        user(p).only(100, 1);
    }

    private static void itemQuest() throws Exception {
        QuestDefinition q = QuestFactory.get(6);
        Player p = player(q);
        QuestProgress.accept(p, q, q.startNpc, true);
        PlayerGains.giveItem(p, (short) 5311, 14);
        complete(p, 62, 6, 255, 999);
        eq("one missing", 0, status(p, 86));
        eq("nothing taken", 14, PlayerGains.countItem(p, (short) 5311));
        PlayerGains.giveItem(p, (short) 5311, 3);
        user(p).sent.clear();
        receive(p, 87, new EndianWriter());
        EndianReader r = user(p).only(87, 25);
        r.skip(3);
        eq("completable", (byte) 2, r.readByte());
        r.skip(3);
        eq("held", (byte) 17, r.readByte());

        complete(p, 61, 6, 255, 999);
        eq("wrong npc", 0, status(p, 86));
        complete(p, 62, 6, 255, objectOf(p, 62));
        eq("completed", 3, status(p, 86));
        eq("rest", 2, PlayerGains.countItem(p, (short) 5311));
        eq("zed", 4000, p.getZed());
        eq("exp", 2050L, p.getExp());
    }

    private static void npcClickQuest() throws Exception {
        final short item = 4414;
        QuestDefinition q = QuestFactory.get(4);
        eq("items", "[4414x1]", text(q.items));
        Player p = player(q);
        receive(p, 355, shorts(523));
        eq("without the quest", 0, PlayerGains.countItem(p, item));
        QuestProgress.accept(p, q, q.startNpc, false);
        receive(p, 355, shorts(18));
        eq("another npc", 0, PlayerGains.countItem(p, item));
        complete(p, 18, 4, 255, 999);
        eq("not completable yet", 0, status(p, 86));
        receive(p, 355, shorts(523));
        receive(p, 355, shorts(523));
        eq("only one", 1, PlayerGains.countItem(p, item));
        complete(p, 18, 4, 255, objectOf(p, 18));
        eq("completed", 3, status(p, 86));
        eq("item taken", 0, PlayerGains.countItem(p, item));
        receive(p, 355, shorts(523));
        eq("not again", 0, PlayerGains.countItem(p, item));

        p = player(q);
        QuestProgress.accept(p, q, q.startNpc, false);
        enter(p, 301);
        receive(p, 355, shorts(523));
        eq("from another map", 0, PlayerGains.countItem(p, item));
    }

    private static void choiceQuest() throws Exception {
        QuestDefinition q = QuestFactory.get(143);
        System.out.println("choice quest " + q + " " + text(q.choices));
        eq("has choices", true, q.choices.length > 1);
        int place = q.completeAt.stream().filter(i -> spawned(i >>> 16, i & 0xFFFF)).findFirst().get();
        Player p = player(null);
        enter(p, place >>> 16);
        QuestProgress.accept(p, q, q.startNpc, true);
        for (Stack i : q.items) PlayerGains.giveItem(p, (short) i.id, i.count);
        for (Stack k : q.kills) for (int i = 0; i < k.count; i++) QuestProgress.onNpcKilled(p, k.id);
        for (int choice : new int[]{255, 100, 8, q.choices.length}) {
            complete(p, place & 0xFFFF, q.id, choice, 999);
            eq("choice " + choice, 0, status(p, 86));
        }
        complete(p, place & 0xFFFF, q.id, 1, 999);
        eq("completed", 3, status(p, 86));
        eq("chosen", q.choices[1].count, PlayerGains.countItem(p, (short) q.choices[1].id));
        eq("not chosen", 0, PlayerGains.countItem(p, (short) q.choices[0].id));
    }

    private static void deliverQuest() throws Exception {
        QuestDefinition q = find(d -> d.deliverItem != 0 && d.items.length == 0 && d.kills.length == 0 && d.mission == 0 && d.time == 0 && d.choices.length == 0
                && Arrays.stream(d.rewards).noneMatch(i -> i.id == d.deliverItem));
        Player p = player(q);
        PlayerGains.giveItem(p, (short) 380, 1);
        accept(p, q, objectOf(p, q.startNpc));
        EndianReader r = user(p).only(85, 8);
        r.skip(4);
        eq("accepted", (byte) 1, r.readByte());
        eq("slot", (byte) 1, r.readByte());
        eq("item", (short) q.deliverItem, r.readShort());
        eq("given", 1, PlayerGains.countItem(p, (short) q.deliverItem));
        receive(p, 88, shorts(q.id));
        eq("taken back", 0, PlayerGains.countItem(p, (short) q.deliverItem));

        while (PlayerGains.giveItem(p, (short) 380, 1)) ;
        accept(p, q, objectOf(p, q.startNpc));
        eq("no space", 0, status(p, 85));
        eq("not active", false, QuestProgress.isActive(p, q.id));

        p = player(q);
        accept(p, q, objectOf(p, q.startNpc));
        int place = q.completeAt.iterator().next();
        enter(p, place >>> 16);
        complete(p, place & 0xFFFF, q.id, 255, 999);
        eq("delivered", 3, status(p, 86));
        eq("handed over", 0, PlayerGains.countItem(p, (short) q.deliverItem));
    }

    private static void missionQuest() throws Exception {
        QuestDefinition q = QuestFactory.get(44);
        int[] tier = new int[1];
        QuestProgress.setHooks(new QuestHooks() {
            @Override
            public void advanceJob(Player player, int t) {
                tier[0] = t;
            }
        });
        Player p = player(null);
        QuestProgress.accept(p, q, q.startNpc, true);
        for (Stack i : q.items) PlayerGains.giveItem(p, (short) i.id, i.count);
        for (Stack k : q.kills) for (int i = 0; i < k.count; i++) QuestProgress.onNpcKilled(p, k.id);
        eq("mission not cleared", false, QuestProgress.isCompletable(p, q, QuestProgress.getLog(p).get(44)));
        QuestProgress.onMissionCleared(p, 12);
        eq("another mission", false, QuestProgress.getLog(p).get(44).missionCleared);
        user(p).sent.clear();
        QuestProgress.onMissionCleared(p, 11);
        EndianReader r = user(p).only(100, 5);
        r.skip(4);
        eq("mission mark", (byte) 1, r.readByte());
        if (q.deliverItem == 0) eq("completable", true, QuestProgress.isCompletable(p, q, QuestProgress.getLog(p).get(44)));
        eq("completed", true, QuestProgress.complete(p, q, 999, 0, false));
        eq("advancement", 1, tier[0]);

        QuestLog log = new QuestLog();
        log.start(44);
        Stack[] required = QuestFactory.parseKills("5x2,6x1");
        eq("1", false, log.addMissionKill(q, required, 5));
        eq("2", false, log.addMissionKill(q, required, 6));
        eq("3", true, log.addMissionKill(q, required, 5));
        eq("4", false, log.addMissionKill(q, required, 5));
    }

    private static void timedQuest() {
        QuestDefinition q = QuestFactory.get(313);
        Player p = player(null);
        QuestProgress.accept(p, q, q.startNpc, true);
        for (Stack i : q.items) PlayerGains.giveItem(p, (short) i.id, i.count);
        eq("has to wait", false, QuestProgress.isCompletable(p, q, QuestProgress.getLog(p).get(313)));
    }

    private static void npcTalk() throws Exception {
        QuestDefinition q = QuestFactory.get(6);
        Player p = player(q);
        for (int id : q.prerequisites) {
            QuestProgress.getLog(p).start(id);
            QuestProgress.getLog(p).complete(id);
        }
        eq("available", "2", lists(p, 62, 6));
        QuestProgress.accept(p, q, 62, true);
        if (q.progressAt.contains(QuestDefinition.place(q.startMap, 62))) eq("in progress", "1", lists(p, 62, 6));
        PlayerGains.giveItem(p, (short) 5311, 15);
        eq("completable", "0", lists(p, 62, 6));
        complete(p, 62, 6, 255, 999);
        eq("completed", "", lists(p, 62, 6));
        user(p).sent.clear();
        receive(p, 84, shorts(9999, 999));
        eq("npc that isn't there", 0, user(p).all(84).size());

        // every npc of every map, with as much available as possible
        Player all = player(null);
        for (QuestDefinition d : QuestFactory.getQuests()) {
            all.setMapId(d.startMap);
            int size = QuestProgress.getNpcQuests(all, d.startNpc).values().stream().mapToInt(HashSet::size).sum();
            eq("quests of npc " + d.startNpc, true, size <= 16);
        }
    }

    // which of the three lists the quest is in
    private static String lists(Player p, int npcID, int questID) throws Exception {
        user(p).sent.clear();
        receive(p, 84, shorts(npcID, objectOf(p, npcID)));
        EndianReader r = user(p).all(84).get(0);
        eq("npc", (short) npcID, r.readShort());
        String in = "";
        for (int list = 0; list < 3; list++) {
            for (int n = r.readByte(); n > 0; n--) if (r.readShort() == questID) in += list;
        }
        eq("nothing after the lists", 0, r.available());
        return in;
    }

    private static void rewardRollback() throws Exception {
        QuestDefinition q = QuestFactory.get(18);
        Player p = player(null);
        QuestProgress.accept(p, q, q.startNpc, true);
        PlayerGains.giveItem(p, (short) 396, 6);
        while (PlayerGains.giveItem(p, (short) 380, 1)) ;
        eq("no space", false, QuestProgress.complete(p, q, 999, 0, false));
        eq("items kept", 6, PlayerGains.countItem(p, (short) 396));
        eq("no reward", 0, PlayerGains.countItem(p, (short) 432));
        eq("still active", true, QuestProgress.isActive(p, 18));
        PlayerGains.takeItem(p, (short) 380, PlayerGains.countItem(p, (short) 380));
        p.setZed(Integer.MAX_VALUE);
        eq("too much money", false, QuestProgress.complete(p, q, 999, 0, false));
        eq("items kept", 6, PlayerGains.countItem(p, (short) 396));
        eq("reward taken back", 0, PlayerGains.countItem(p, (short) 432));
        p.setZed(0);
        eq("completes", true, QuestProgress.complete(p, q, 999, 0, false));
        eq("reward", 10, PlayerGains.countItem(p, (short) 432));
    }

    private static void simultaneous() throws Exception {
        QuestDefinition q = QuestFactory.get(6);
        for (int round = 0; round < 200; round++) {
            Player p = player(null);
            QuestProgress.accept(p, q, 62, true);
            PlayerGains.giveItem(p, (short) 5311, 45);
            CountDownLatch start = new CountDownLatch(1);
            Thread[] threads = new Thread[4];
            for (int i = 0; i < threads.length; i++) {
                threads[i] = new Thread(() -> {
                    try {
                        start.await();
                        QuestProgress.complete(p, q, 999, 0, false);
                    } catch (InterruptedException ignored) {
                    }
                });
                threads[i].start();
            }
            start.countDown();
            for (Thread t : threads) t.join();
            eq("rewarded once", 4000, p.getZed());
            eq("taken once", 30, PlayerGains.countItem(p, (short) 5311));
        }
    }

    private static void persistence() throws Exception {
        try (Connection con = DriverManager.getConnection("jdbc:h2:mem:quests")) {
            Trunk.migrate(con);
            Trunk.migrate(con); // has to be repeatable
            con.createStatement().execute("insert into users values (default, 'a', 'b')");
            con.createStatement().execute("insert into players (account_id, username, hair, eyes, gender) values (1, 'tester', 0, 0, 1)");

            QuestDefinition q = find(d -> d.kills.length > 0 && d.kills[0].count > 2 && d.deliverItem == 0);
            Player p = player(null);
            p.setId(1);
            QuestProgress.accept(p, q, q.startNpc, true);
            QuestProgress.onNpcKilled(p, q.kills[0].id);
            QuestProgress.onNpcKilled(p, q.kills[0].id);
            QuestProgress.accept(p, QuestFactory.get(44), 0, true);
            QuestProgress.onMissionCleared(p, 11);
            QuestProgress.accept(p, QuestFactory.get(6), 62, true);
            QuestProgress.complete(p, QuestFactory.get(6), 999, 0, true);
            Thread.sleep(1200);
            con.setAutoCommit(false);
            p.save(con);
            p.save(con);

            Player loaded = load(con);
            eq("completed", true, QuestProgress.isCompleted(loaded, 6));
            eq("active", 2, QuestProgress.getLog(loaded).getActive().size());
            eq("kills", 2, QuestProgress.getLog(loaded).get(q.id).kills[0]);
            eq("mission", true, QuestProgress.getLog(loaded).get(44).missionCleared);

            loaded.setUser(p.getUser());
            user(loaded).sent.clear();
            Features.onGameEnter(loaded);
            EndianReader r = user(loaded).only(83, 2 + 3 * 9);
            r.skip(2 + 5);
            eq("seconds", true, r.readInt() >= 1);
            user(loaded).only(100, 1 + 2 * 4);

            // a player nobody loaded quests for must not erase them
            Player other = player(null);
            other.setId(1);
            other.save(con);
            eq("kept", true, QuestProgress.isCompleted(load(con), 6));

            con.createStatement().execute("delete from players where id = 1");
            try (ResultSet rs = con.createStatement().executeQuery("select count(*) from quest_progress")) {
                rs.next();
                eq("deleted with the player", 0, rs.getInt(1));
            }

            Commands.Command command = Commands.getCommands().get("quest");
            for (String line : new String[]{"", "list", "info 44", "npc 62", "accept 6", "kill 5", "complete 6", "reset 6", "clear 11", "info 1x"}) {
                try {
                    System.out.println("/quest " + line + " -> " + command.handler.run(p, line.isEmpty() ? new String[0] : line.split(" ")));
                } catch (NumberFormatException e) {
                    System.out.println("/quest " + line + " -> " + e.getMessage());
                }
            }
        }
    }

    private static Player load(Connection con) throws Exception {
        try (PreparedStatement ps = con.prepareStatement("select * from players where id = 1"); ResultSet rs = ps.executeQuery()) {
            rs.next();
            Player player = new Player();
            player.load(con, rs);
            return player;
        }
    }
}
