package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.server.world.Physics;
import com.izarooni.wkem.service.ServerHandler;
import com.izarooni.wkem.util.Trunk;
import com.izarooni.wkem.util.Vector2D;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Needs the data files in ./value; requests go through {@link ServerHandler} like those of a client
 */
public class SkillsTest {

    private static final int PowerUp = 569, UpperFlash = 565, WeaponMastery = 567, MaximumHP = 255;
    private static final ServerHandler handler = new ServerHandler(null);
    private static int checks;

    /** remembers packets instead of sending them */
    private static class Session extends DummySession {
        final List<ByteBuffer> sent = new ArrayList<>();

        @Override
        public synchronized WriteFuture write(Object message) {
            sent.add(ByteBuffer.wrap(((EndianWriter) message).array()).order(ByteOrder.LITTLE_ENDIAN));
            return null;
        }

        /** @return the body of the last packet with the opcode, or null */
        synchronized ByteBuffer last(int op) {
            for (int i = sent.size() - 1; i >= 0; i--) {
                if (sent.get(i).getShort(0) == op) {
                    ByteBuffer b = sent.get(i);
                    b.position(2);
                    return b.slice().order(ByteOrder.LITTLE_ENDIAN);
                }
            }
            return null;
        }

        synchronized List<Integer> opcodes() {
            List<Integer> l = new ArrayList<>();
            for (ByteBuffer b : sent) l.add((int) b.getShort(0));
            return l;
        }

        synchronized void clear() {
            sent.clear();
        }
    }

    private static void check(boolean condition, String what) {
        checks++;
        if (!condition) throw new AssertionError(what);
    }

    private static void equal(long actual, long expected, String what) {
        check(actual == expected, what + ": expected " + expected + ", got " + actual);
    }

    private static Player player(int id, int job, int level) {
        Player p = new Player();
        p.setId(id);
        p.setUsername("player" + id);
        p.setJob((byte) job);
        p.setLevel((byte) level);
        p.setHp(50);
        p.setMp(50);
        User user = new User(new Session());
        user.setPlayer(p);
        p.setUser(user);
        user.getSession().setAttribute(User.SessionAttribute, user);
        p.recalculate();
        return p;
    }

    private static Session session(Player p) {
        return (Session) p.getUser().getSession();
    }

    /** body values: Byte, Short, Integer */
    private static void request(Player p, int op, Number... body) throws Exception {
        EndianWriter w = new EndianWriter();
        w.writeShort(op);
        w.writeInt(0);
        for (Number n : body) {
            if (n instanceof Byte) w.write(n.intValue());
            else if (n instanceof Short) w.writeShort(n.intValue());
            else w.writeInt(n.intValue());
        }
        handler.messageReceived(p.getUser().getSession(), new EndianReader(w.array()));
    }

    private static Byte b(int v) {
        return (byte) v;
    }

    private static Short s(int v) {
        return (short) v;
    }

    private static void cast(Player p, int skillID) throws Exception {
        request(p, 30, b(1), b(0), s(p.getId()), s(skillID), b(-1), b(1), s(100), s(200), 7);
    }

    private static void effect(Player p, int type, int target, int skillID) throws Exception {
        request(p, 71, b(type), s(p.getId()), s(target), s(skillID), b(1), s(0), s(0), s(0), 7);
    }

    public static void main(String[] args) {
        try {
            run();
            System.out.println("OK, " + checks + " checks");
            System.exit(0); // the scheduler's threads don't end by themselves
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        }
    }

    private static void run() throws Exception {
        DataReader.createCache();
        Features.init();

        templates();
        gameEnter();
        learning();
        concurrentLearning();
        casting();
        buffs();
        npcEffects();
        hotkeys();
        persistence();
        commands();
        malformed();
    }

    private static void templates() {
        equal(SkillFactory.getSkills().count(), 575, "records");
        equal(SkillFactory.getSkills().filter(TemplateSkill::isLearnable).count(), 181, "learnable skills");
        TemplateSkill t = SkillFactory.get(PowerUp);
        check(t.name.equals("Power Up"), t.name);
        equal(t.classNo, 1, "class");
        equal(t.maxLevel, 10, "max level");
        equal(t.cooldown[0], 35, "cooldown");
        equal(t.duration[0], 75, "duration 1");
        equal(t.duration[9], 210, "duration 10");
        equal(t.mpCost[0], 49, "mp cost");
        equal(t.requiredLevel[0], 20, "required level");
        equal(t.affectedStat[0], 1, "stat");
        equal(t.statIncrease[0], 8, "increase");
        check(t.isPercent(1), "percent");
        check(!SkillFactory.get(72).isLearnable(), "item skills can't be learned");
        check(SkillFactory.get(20) == null && SkillFactory.get(-1) == null && SkillFactory.get(65535) == null, "missing skill");
        SkillFactory.getSkills().filter(TemplateSkill::isLearnable).forEach(x -> {
            for (int i = 0; i < 3; i++) {
                check(x.requiredSkills[i] == 0 || SkillFactory.get(x.requiredSkills[i]) != null, "prerequisite of " + x);
            }
            for (int i = 0; i < x.maxLevel; i++) check(x.skillPointCost[i] > 0 && x.cooldown[i] >= 0, "costs of " + x);
        });
    }

    private static void gameEnter() {
        Player p = player(10, 1, 20);
        SkillBook book = Skills.getBook(p);
        book.setLevel(UpperFlash, 3);
        book.setLevel(PowerUp, 2);
        book.setReadyAt(PowerUp, System.currentTimeMillis() + 9500);
        book.addSkillPoints(321);
        book.setHotkey(0, new SkillBook.Hotkey(2, UpperFlash));
        book.setHotkey(25, new SkillBook.Hotkey(1, 392));
        p.getStorage().get(StorageType.Item).putItem((byte) 0, new Item((short) 392, 7));
        p.recalculate();

        byte[] bytes = GamePacketCreator.getPlayerInfo(p).array();
        ByteBuffer w = ByteBuffer.wrap(bytes, 2, bytes.length - 2).slice().order(ByteOrder.LITTLE_ENDIAN);
        // walk through it like the client [00446B10]
        equal(w.getShort(4), 10, "player id");
        int stats = 736 - 120;
        equal(w.getShort(stats + 12), p.getHp(), "hp");
        equal(w.getShort(stats + 35 * 2 + 4), 321, "skill points");
        int o = 736;
        int equip = w.get(o++), item = w.get(o++);
        equal(equip, 1, "equip bags");
        equal(item, 1, "item bags");
        o += equip * 300;
        equal(w.getShort(o), 392, "first item");
        equal(w.getShort(o + 40), 7, "its quantity");
        o += item * 300;
        equal(w.get(o++), 0, "warehouse bags");
        equal(w.get(o++), 2, "skill count");
        equal(w.getShort(o), UpperFlash, "first skill");
        equal(w.getShort(o + 2), 3, "its level");
        equal(w.getInt(o + 4), 0, "its cooldown");
        equal(w.getShort(o + 8), PowerUp, "second skill");
        equal(w.getInt(o + 12), 10, "its cooldown");
        o += 16;
        equal(w.get(o++), 2, "quick slots");
        equal(w.get(o), 0, "slot");
        equal(w.get(o + 1), 2, "type");
        equal(w.getShort(o + 2), UpperFlash, "id");
        equal(w.get(o + 4), 25, "second slot");
        equal(w.getShort(o + 6), 392, "second id");
        equal(o + 8, w.capacity(), "end of the packet");

        equal(GamePacketCreator.getPlayerUpdateLocalStats(p).length(), 2 + 120, "Player_Update_Stats");
        equal(GamePacketCreator.getPlayerAppear(p).length(), 2 + 160, "Player_Appear");
    }

    private static void learning() throws Exception {
        Player p = player(11, 1, 20);
        Session s = session(p);

        request(p, 72, s(UpperFlash));
        equal(s.last(72).capacity(), 1, "refused without skill points");
        equal(s.last(72).get(0), 1, "refused without skill points");

        Skills.addSkillPoints(p, 5);
        equal(s.last(94).get(0), 3, "skill point notification");
        equal(s.last(94).getInt(1), 5, "skill point notification");
        request(p, 72, s(UpperFlash));
        ByteBuffer r = s.last(72);
        equal(r.capacity(), 6, "size");
        equal(r.get(0), 0, "success");
        equal(r.getShort(1), UpperFlash, "skill");
        equal(r.get(3), 1, "level");
        equal(r.getShort(4), 4, "remaining points");

        for (int id : new int[]{72, 573 + 5, 20, 799, 65535, 0, 295}) {
            request(p, 72, s(id));
            equal(s.last(72).capacity(), 1, "item skill, other job or missing skill " + id);
        }
        equal(Skills.getSkillPoints(p), 4, "nothing was paid");

        p.setLevel((byte) 19);
        request(p, 72, s(PowerUp));
        equal(s.last(72).get(0), 1, "level too low");
        p.setLevel((byte) 20);

        // every skill with prerequisites
        SkillFactory.getSkills().filter(t -> t.isLearnable() && t.requiredSkills[0] != 0).forEach(t -> {
            Player q = player(12, t.classNo, 127);
            Skills.getBook(q).addSkillPoints(1000);
            check(Skills.checkLearn(q, t) != null, "prerequisites of " + t);
            for (int i = 0; i < 3; i++) {
                if (t.requiredSkills[i] != 0) Skills.getBook(q).setLevel(t.requiredSkills[i], t.requiredSkillLevels[i]);
            }
            String reason = Skills.checkLearn(q, t);
            check(reason == null || reason.startsWith("requires an equipped item"), t + ": " + reason);
        });

        // passive bonus and the maximum level
        Player q = player(13, 1, 50);
        q.recalculate();
        int hp = q.getMaxHp(), attack = q.getDynamicStats().getMaxWeaponAttack();
        Skills.getBook(q).addSkillPoints(1000);
        Skills.getBook(q).setLevel(159, 5); // prerequisites
        Skills.getBook(q).setLevel(585, 3);
        for (int i = 0; i < 40; i++) request(q, 72, s(MaximumHP));
        equal(Skills.getSkillLevel(q, MaximumHP), 10, "maximum level");
        equal(Skills.getSkillPoints(q), 980, "points spent");
        equal(q.getMaxHp(), hp + 11, "maximum hp");
        q.recalculate();
        equal(q.getMaxHp(), hp + 11, "bonus isn't added twice");
        equal(session(q).last(59).getShort(16), hp + 11, "maximum hp in Player_Update_Stats");
        request(q, 72, s(WeaponMastery));
        equal(q.getDynamicStats().getMaxWeaponAttack(), attack + 4, "weapon mastery");
        Skills.resetSkills(q);
        equal(Skills.getSkillPoints(q), 1000 + 5 + 3, "points returned, also those of the prerequisites");
        equal(q.getMaxHp(), hp, "bonus removed");
    }

    private static void concurrentLearning() throws Exception {
        for (int round = 0; round < 50; round++) {
            Player p = player(14, 1, 50);
            Skills.getBook(p).addSkillPoints(5);
            Player zed = player(15, 1, 50);
            Skills.getBook(zed).addSkillPoints(1000);
            TemplateSkill guild = SkillFactory.get(12);
            zed.setZed(guild.zedCost[0]);
            CountDownLatch start = new CountDownLatch(1);
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                Thread t = new Thread(() -> {
                    try {
                        start.await();
                        for (int n = 0; n < 5; n++) {
                            Skills.learn(p, SkillFactory.get(UpperFlash));
                            Skills.learn(zed, guild);
                        }
                    } catch (InterruptedException ignored) {
                    }
                });
                threads.add(t);
                t.start();
            }
            start.countDown();
            for (Thread t : threads) t.join();
            equal(Skills.getSkillLevel(p, UpperFlash) + Skills.getSkillPoints(p), 5, "skill points are spent once");
            int level = Skills.getSkillLevel(zed, 12);
            check(level <= 1, "money is spent once");
            equal(zed.getZed(), level == 1 ? 0 : guild.zedCost[0], "money");
        }
    }

    private static void casting() throws Exception {
        Map map = new Map(301);
        Player p = player(20, 1, 20), other = player(21, 1, 20);
        map.addEntity(p);
        map.addEntity(other);
        SkillBook book = Skills.getBook(p);
        p.setMp(50);
        book.setLevel(PowerUp, 1);

        session(p).clear();
        session(other).clear();
        cast(p, UpperFlash);
        check(session(other).last(30) == null, "not learned");
        cast(p, PowerUp);
        ByteBuffer r = session(other).last(30);
        equal(r.capacity(), 24, "size");
        equal(r.getShort(2), 20, "player");
        equal(r.getShort(4), PowerUp, "skill");
        equal(r.get(6), -1, "direction");
        equal(r.get(7), 1, "level");
        equal(p.getMp(), 1, "mp");
        equal(session(p).last(58).getShort(2), 1, "mp in the packet");
        equal(Skills.getRecentCast(p, PowerUp, 1000), 1, "recent cast");
        equal(Skills.getRecentCast(p, UpperFlash, 1000), 0, "no recent cast");

        session(other).clear();
        p.setMp(50);
        cast(p, PowerUp);
        check(session(other).last(30) == null, "on cooldown");
        equal(p.getMp(), 50, "nothing was paid");
        book.clearCooldowns();
        p.setMp(48);
        cast(p, PowerUp);
        check(session(other).last(30) == null, "not enough mp");
        p.setMp(49);
        p.setHp(0);
        cast(p, PowerUp);
        check(session(other).last(30) == null, "dead");
        p.setHp(50);

        // someone else's id
        request(p, 30, b(1), b(0), s(21), s(PowerUp), b(1), b(1), s(0), s(0), 1);
        check(session(other).last(30) == null, "impersonation");

        // basic attacks need no learning, only the weapon
        cast(p, 1);
        check(session(other).last(30) == null, "no sword");
        Item sword = com.izarooni.wkem.io.ItemFactory.findItems("").filter(i -> i.itemTypeId == 1 && i.slotNo > 0)
                .map(i -> new Item((short) i.id)).findFirst().get();
        p.getStorage().get(StorageType.Equipped).equipItem(sword);
        p.recalculate();
        cast(p, 1);
        check(session(other).last(30) != null, "basic attack");

        check(SkillDamage.getMaxDamage(p, 1, 1) >= p.getDynamicStats().getMaxWeaponAttack(), "damage of a basic attack");
        check(SkillDamage.getMaxDamage(p, UpperFlash, 1) > SkillDamage.getMaxDamage(p, 1, 1), "damage of a skill");
        equal(SkillDamage.getMaxDamage(p, WeaponMastery, 1), 0, "damage of a passive skill");
        equal(SkillDamage.getMaxTargets(UpperFlash), 10, "targets");
    }

    private static void buffs() throws Exception {
        Map map = new Map(301);
        Player p = player(30, 1, 20), other = player(31, 1, 20);
        map.addEntity(p);
        map.addEntity(other);
        p.setStr((short) 100);
        SkillBook book = Skills.getBook(p);
        book.setLevel(PowerUp, 1);
        cast(p, PowerUp);
        session(p).clear();
        session(other).clear();

        effect(p, 0, 31, PowerUp);
        check(session(p).last(71) == null, "not in the same party");
        effect(p, 0, 30, PowerUp);
        ByteBuffer r = session(other).last(71);
        equal(r.capacity(), 26, "size");
        equal(r.get(0), 0, "target type");
        equal(r.getShort(1), 30, "caster");
        equal(r.getShort(3), 30, "target");
        equal(r.getShort(5), PowerUp, "skill");
        equal(r.get(7), 1, "level");
        check(r.getFloat(18) == Physics.XVelocity && r.getFloat(22) == Physics.YVelocity, "speed");
        List<Integer> ops = session(p).opcodes();
        check(ops.indexOf(71) >= 0 && ops.indexOf(71) < ops.indexOf(59), "stats follow the effect");
        equal(session(p).last(59).getShort(0), 108, "str");
        equal(session(p).last(59).getShort(120 - 42), 8, "bonus str");
        session(p).clear();
        effect(p, 0, 30, PowerUp);
        check(session(p).last(71) == null, "one effect for each cast");

        // others that enter the map see it
        ByteBuffer appear = ByteBuffer.wrap(GamePacketCreator.getPlayerAppear(p).array()).order(ByteOrder.LITTLE_ENDIAN);
        equal(appear.getShort(2 + 118), PowerUp, "buff id");
        equal(appear.getShort(2 + 132), 1, "buff level");
        equal(appear.getShort(2 + 146), 75, "buff duration");

        request(p, 99, s(PowerUp));
        equal(session(other).last(89).capacity(), 14, "size");
        equal(session(other).last(89).getShort(4), PowerUp, "ended skill");
        equal(session(p).last(59).getShort(0), 100, "str is back");
        int sent = session(p).sent.size();
        request(p, 99, s(PowerUp));
        equal(session(p).sent.size(), sent, "the answer to the end isn't answered");

        // speed, evasion, limit
        check(SkillEffects.apply(p, p, 67, 1), "green potion");
        check(session(p).last(59).getFloat(62) == Physics.XVelocity + 1, "walking speed");
        int[] ids = {68, 370, 382, 383, 384, 435};
        for (int id : ids) check(SkillEffects.apply(p, p, id, 1), "buff " + id);
        check(!SkillEffects.apply(p, p, 558, 1), "at most 7");
        check(SkillEffects.apply(p, p, 67, 1), "but one can be renewed");
        for (int id : ids) SkillEffects.end(p, id);
        SkillEffects.end(p, 67);
        equal(Float.floatToIntBits(Skills.getWalkSpeed(p)), Float.floatToIntBits(Physics.XVelocity), "speed is back");

        // evasion in percent of the evasion before any skill
        p.recalculate();
        p.getDynamicStats().addEvasion(200 - p.getDynamicStats().getEvasion());
        new SkillBonuses(p.getDynamicStats()).add(SkillFactory.get(707), 1, true);
        equal(p.getDynamicStats().getEvasion(), 230, "15% evasion");
        p.recalculate();

        // healing
        p.setHp(10);
        check(SkillEffects.apply(p, p, 65, 1), "potion");
        equal(p.getHp(), Math.min(p.getMaxHp(), 10 + SkillFactory.get(65).heal[0]), "healed");

        // expiry by the periodic task
        book.putBuff(new SkillBook.Buff(SkillFactory.get(404), 1, System.currentTimeMillis() - 29500));
        check(SkillEffects.apply(p, p, 67, 1), "registers the player");
        session(p).clear();
        Thread.sleep(1500);
        check(book.findBuff(404) == null, "expired");
        check(book.findBuff(67) != null, "the other didn't");
        equal(session(p).last(89).getShort(4), 404, "client is told");
    }

    private static void npcEffects() throws Exception {
        int mapID = 301;
        Map map = null;
        for (; mapID < 1200; mapID++) {
            try {
                map = new Map(mapID);
            } catch (RuntimeException e) {
                continue;
            }
            if (map.getNpcs() != null && !map.getNpcs().isEmpty()) break;
        }
        Npc npc = map.getNpcs().values().iterator().next();
        npc.setHp(100);
        npc.setVelocity(new Vector2D(2f, 0f));
        Player p = player(40, 14, 127);
        map.addEntity(p);
        p.setLocation(new Vector2D(npc.getLocation()));
        TemplateSkill blizzard = SkillFactory.get(670); // 50% chance to stop
        int hits = 0;
        for (int i = 0; i < 200; i++) if (SkillEffects.applyToNpc(p, npc, blizzard, 1)) hits++;
        check(hits > 60 && hits < 140, "chance: " + hits);
        ByteBuffer r = session(p).last(71);
        equal(r.get(0), 1, "target type");
        equal(r.getShort(3), npc.getObjectID(), "target");
        check(r.getFloat(18) == 0, "stopped");
        session(p).clear();
        effect(p, 1, npc.getObjectID(), 670);
        check(session(p).last(71) == null, "not learned");
        Thread.sleep(blizzard.duration[0] * 1000L + 1000);
        check(session(p).last(89) != null && session(p).last(89).getFloat(6) == 2f, "moves again");
    }

    private static void hotkeys() throws Exception {
        Player p = player(50, 1, 20);
        Session s = session(p);
        SkillBook book = Skills.getBook(p);
        book.setLevel(UpperFlash, 1);
        p.getStorage().get(StorageType.Item).putItem((byte) 0, new Item((short) 392, 7));

        request(p, 68, b(3), s(UpperFlash), b(2));
        ByteBuffer r = s.last(68);
        equal(r.capacity(), 5, "size");
        equal(r.get(1), 3, "slot");
        equal(r.getShort(2), UpperFlash, "id");
        equal(r.get(4), 2, "type");
        request(p, 68, b(4), s(392), b(1));
        equal(s.last(68).get(0), 0, "item");
        Object[][] bad = {{26, UpperFlash, 2}, {-1, UpperFlash, 2}, {0, PowerUp, 2}, {0, 393, 1}, {0, UpperFlash, 3}};
        for (Object[] x : bad) {
            request(p, 68, b((int) x[0]), s((int) x[1]), b((int) x[2]));
            equal(s.last(68).capacity(), 1, "refused " + x[0] + " " + x[1] + " " + x[2]);
        }

        request(p, 70, b(3), s(UpperFlash), b(2), b(4));
        r = s.last(70);
        equal(r.capacity(), 9, "size");
        equal(r.get(1), 3, "slot a");
        equal(r.getShort(2), 392, "id a");
        equal(r.get(4), 1, "type a");
        equal(r.get(5), 4, "slot b");
        equal(r.getShort(6), UpperFlash, "id b");
        equal(r.get(8), 2, "type b");
        request(p, 70, b(3), s(UpperFlash), b(2), b(4));
        equal(s.last(70).capacity(), 1, "slot has something else");

        request(p, 69, b(3));
        equal(s.last(69).capacity(), 2, "size");
        check(book.getHotkey(3) == null, "cleared");
        request(p, 69, b(99));
        equal(s.last(69).get(0), 1, "refused");

        // the key settings also have quick slots
        Number[] keyboard = new Number[498];
        for (int i = 0; i < keyboard.length; i++) keyboard[i] = b(i < 420 && i % 5 == 4 ? 16 : 0);
        keyboard[10] = b(9);
        keyboard[11] = b(2);
        keyboard[12] = b(UpperFlash);
        keyboard[13] = b(UpperFlash >> 8);
        keyboard[14] = b(7);
        keyboard[497] = b(55);
        request(p, 410, keyboard);
        equal(book.getHotkey(7).id, UpperFlash, "quick slot of the key settings");
        request(p, 69, b(7));
        s.clear();
        Features.onGameEnter(p);
        r = s.last(410);
        equal(r.capacity(), 499, "size");
        equal(r.get(0), 1, "has settings");
        equal(r.get(1 + 10), 9, "entry");
        equal(r.getShort(1 + 12), 0, "current quick slot, not the saved one");
        equal(r.get(498), 55, "last byte");
        s.clear();
        // settings without a single key would make the client act as if all of its shortcuts were held down
        Number[] empty = new Number[498];
        Arrays.fill(empty, b(0));
        request(p, 410, empty);
        equal(book.getKeyboard()[497], 55, "empty key settings are ignored");

        Player q = player(51, 1, 1);
        s = session(q);
        Skills.getBook(q).setHotkey(6, new SkillBook.Hotkey(2, UpperFlash));
        s.clear();
        Features.onGameEnter(q);
        r = s.last(410);
        equal(r.capacity(), 1, "size");
        equal(r.get(0), 0, "default keys");
        r = s.last(68);
        equal(r.get(1), 6, "quick slot sent again");
        equal(r.getShort(2), UpperFlash, "quick slot skill");
        check(s.opcodes().lastIndexOf(68) > s.opcodes().indexOf(410), "after the keys, which clear it");
    }

    private static void persistence() throws Exception {
        try (Connection con = DriverManager.getConnection("jdbc:h2:mem:skills", "root", "")) {
            Trunk.migrate(con);
            Trunk.migrate(con); // must be possible more than once
            con.setAutoCommit(false);
            try (Statement st = con.createStatement()) {
                st.execute("insert into users values (1, 'test', 'test')");
                st.execute("insert into players (account_id, id, username, hair, eyes, gender) values (1, 60, 'saved', 0, 0, 0)");
            }
            Player p = player(60, 1, 20);
            SkillBook book = Skills.getBook(p);
            long ready = System.currentTimeMillis() + 60000;
            book.setLevel(UpperFlash, 4);
            book.setReadyAt(UpperFlash, ready);
            book.addSkillPoints(17);
            book.setHotkey(5, new SkillBook.Hotkey(2, UpperFlash));
            byte[] keyboard = new byte[498];
            keyboard[497] = 1;
            book.setKeyboard(keyboard);
            for (int i = 0; i < 2; i++) p.save(con); // replaces the rows

            Player q = new Player();
            try (PreparedStatement ps = con.prepareStatement("select * from players where id = 60"); ResultSet rs = ps.executeQuery()) {
                rs.next();
                q.load(con, rs);
            }
            SkillBook loaded = Skills.getBook(q);
            check(loaded != book, "a new book");
            equal(loaded.getLevel(UpperFlash), 4, "level");
            equal(loaded.getReadyAt(UpperFlash), ready, "cooldown");
            equal(loaded.getSkillPoints(), 17, "skill points");
            equal(loaded.getHotkey(5).id, UpperFlash, "quick slot");
            equal(loaded.getKeyboard()[497], 1, "key settings");
            try (Statement st = con.createStatement()) {
                st.execute("delete from players where id = 60");
                try (ResultSet rs = st.executeQuery("select count(*) from player_skills")) {
                    rs.next();
                    equal(rs.getInt(1), 0, "deleted with the player");
                }
            }
        }
    }

    private static void commands() throws Exception {
        Player p = player(70, 1, 20);
        new Map(301).addEntity(p);
        run(p, "addskillpoints", "30");
        equal(Skills.getSkillPoints(p), 30, "skillpoints");
        check(run(p, "listskills", "learnable").contains("565 Upper Flash"), "skills learnable");
        run(p, "setskill", "567", "15");
        equal(session(p).last(271).capacity(), 4 + 1 + 8, "skill list");
        equal(session(p).last(271).get(4), 1, "skill list");
        check(run(p, "listskills").contains("Weapon Mastery 15"), "skills");
        check(run(p, "buff", "67").equals("ok"), "buff");
        run(p, "resetskills");
        equal(Skills.getSkillPoints(p), 45, "resetskills");
        run(p, "nocooldown");
    }

    private static String run(Player p, String name, String... args) throws Exception {
        return Commands.getCommands().get(name).handler.run(p, args);
    }

    /** short bodies and requests before entering the game must not change anything */
    private static void malformed() throws Exception {
        User user = new User(new Session());
        user.getSession().setAttribute(User.SessionAttribute, user);
        for (int op : new int[]{30, 68, 69, 70, 71, 72, 99, 410}) {
            EndianWriter w = new EndianWriter();
            w.writeShort(op);
            w.writeInt(0);
            w.skip(600);
            handler.messageReceived(user.getSession(), new EndianReader(w.array()));
        }
        equal(((Session) user.getSession()).sent.size(), 0, "no answers before entering the game");
    }
}
