package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.skills.Skills;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.Element;
import com.izarooni.wkem.life.meta.Stat;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.LoginPacketCreator;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.util.ScriptRunner;
import org.apache.mina.core.future.WriteFuture;
import org.apache.mina.core.session.DummySession;

import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Run from the project directory, it needs the value directory. Uses an in-memory database
 */
public class JobsFeatureTest {

    static class TestUser extends User {
        final List<ByteBuffer> sent = new ArrayList<>();

        TestUser() {
            super(new DummySession());
        }

        @Override
        public synchronized WriteFuture sendPacket(EndianWriter packet) {
            sent.add(ByteBuffer.wrap(packet.array()).order(ByteOrder.LITTLE_ENDIAN));
            return null;
        }

        // body of the only packet with the opcode
        ByteBuffer take(int opcode, int bodySize) {
            ByteBuffer found = null;
            for (ByteBuffer b : sent) {
                if (b.getShort(0) == opcode) {
                    check("one packet " + opcode, true, found == null);
                    found = b;
                }
            }
            check("packet " + opcode + " sent", true, found != null);
            ByteBuffer body = body(found);
            check("body size of " + opcode, bodySize, body.capacity());
            return body;
        }
    }

    private static int checks;

    static void check(String what, Object expected, Object actual) {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError(what + ": expected " + expected + " but got " + actual);
    }

    static ByteBuffer body(ByteBuffer packet) {
        packet.position(2);
        return packet.slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    static int u16(ByteBuffer b, int offset) {
        return b.getShort(offset) & 0xFFFF;
    }

    static Player create(int job, int level) {
        Player p = new Player();
        p.setUsername("test" + job);
        p.setId(7);
        p.setJob((byte) job);
        p.setGender((byte) 1);
        short[] s = BaseStats.get(job);
        p.setStr(s[0]);
        p.setDex(s[1]);
        p.setInt(s[2]);
        p.setVitality(s[3]);
        p.setLuk(s[4]);
        p.setWisdom(s[5]);
        p.setLevel((short) level);
        p.recalculate();
        TestUser u = new TestUser();
        u.setPlayer(p);
        p.setUser(u);
        return p;
    }

    static List<ByteBuffer> sent(Player p) {
        return ((TestUser) p.getUser()).sent;
    }

    static void request(Player p, int opcode, byte... body) throws Exception {
        PacketRequest r = PacketOperations.handlerOf(opcode).getDeclaredConstructor().newInstance();
        r.setUser(p.getUser());
        if (r.process(new EndianReader(body))) r.run();
    }

    public static void main(String[] args) throws Exception {
        DataReader.createCache();
        new JobsFeature().init();
        baseStats();
        formulas();
        statPacket();
        enterPacket();
        levels();
        statPoints();
        jobChange();
        database();
        concurrency();
        System.out.println("passed " + checks + " checks");
    }

    static void baseStats() {
        // raw numbers of basecharacterstatdata.dat in the order str, dex, int, vit, luk, wis
        int[][] expected = {{13, 9, 3, 17, 5, 6}, {6, 6, 14, 16, 3, 11}, {7, 11, 5, 15, 9, 6}, {6, 13, 8, 8, 5, 7}};
        for (int job = 1; job <= 4; job++) {
            for (int i = 0; i < 6; i++) check("base stat", expected[job - 1][i], (int) BaseStats.get(job)[i]);
        }
        check("jobs above 4 have no stats", 0, (int) BaseStats.get(5)[0]);
    }

    static void formulas() {
        // wooden club, 6 to 11 attack
        Player p = create(1, 1);
        p.getStorage().get(StorageType.Equipped).equipItem(new Item((short) 70));
        p.recalculate();
        ItemStats club = ItemStats.get(70);
        check("club", "6-11", club.minAttack + "-" + club.maxAttack);
        DynamicStats d = p.getDynamicStats();
        check("min attack", 6 + 0 + 5, d.getMinWeaponAttack()); // 6*1/10 + 4*13/10
        check("max attack", 11 + 0 + 5, d.getMaxWeaponAttack());
        check("no range attack with a club", 0, d.getMaxRangeAttack());
        check("defense", club.defense + 0 + 2, d.getPDD()); // 1/5 + 2*13/10
        check("resistance", 0, d.getResistance(Element.Fire)); // 1/5 + 2*3/10
        check("max hp of a new character", 50, p.getMaxHp());

        p.setLevel((short) 33);
        p.setStr((short) 57);
        p.setInt((short) 28);
        p.setLuk((short) 24);
        p.recalculate();
        d = p.getDynamicStats();
        check("attack truncates each term", 6 + 19 + 22, d.getMinWeaponAttack()); // 198/10 + 228/10
        check("defense 33", club.defense + 6 + 11, d.getPDD()); // 33/5 + 114/10
        check("resistance 33", 6 + 5, d.getResistance(Element.Holy)); // 33/5 + 56/10
        check("evasion 33", d.getPDD() + 49 + 4 + club.evasion, d.getEvasion()); // 495/10 + 48/10

        Player scout = create(4, 20);
        scout.getStorage().get(StorageType.Equipped).equipItem(new Item((short) 299));
        scout.recalculate();
        d = scout.getDynamicStats();
        check("bow", 9 + 12 + 5, d.getMinRangeAttack()); // 120/10 + 4*13/10
        check("bow max", 12 + 12 + 5, d.getMaxRangeAttack());

        check("mage uses int", 12 + 5, StatFormula.getAttack(2, 20, 90, 90, 14, 90));
        check("thief uses luk", 12 + 3, StatFormula.getAttack(3, 20, 90, 90, 90, 9));
        check("unknown job", 0, StatFormula.getAttack(0, 20, 90, 90, 90, 9));
    }

    // offsets as read by 004C3330
    static void statPacket() {
        Player p = create(4, 100);
        p.getStorage().get(StorageType.Equipped).equipItem(new Item((short) 299));
        p.setStatPoints(11);
        Skills.changeSkillPoints(p, 12);
        boolean[] on = {true};
        StatModifiers.register((player, stats) -> {
            if (!on[0]) return;
            int i = 1;
            for (DynamicStats.Bonus b : DynamicStats.Bonus.values()) stats.addBonus(b, i++);
        });
        p.recalculate();
        p.setHp(77);
        p.setMp(66);
        DynamicStats d = p.getDynamicStats();
        ByteBuffer b = body(ByteBuffer.wrap(GamePacketCreator.getPlayerUpdateLocalStats(p).array()));
        check("stat packet size", 120, b.capacity());
        for (Stat s : Stat.values()) check("" + s, d.getStat(s), u16(b, s.ordinal() * 2));
        check("strength total includes bonus", 6 + 1, u16(b, 0));
        int[][] fields = {{12, 77}, {14, 66}, {16, p.getMaxHp()}, {18, p.getMaxMp()}, {20, 1000},
                {22, d.getMinWeaponAttack()}, {24, d.getMaxWeaponAttack()}, {26, d.getMinRangeAttack()}, {28, d.getMaxRangeAttack()},
                {30, d.getPDD()}, {32, d.getHitRate()}, {34, d.getEvasion()}, {36, 10},
                {46, d.getDamage(Element.Fire)}, {52, d.getDamage(Element.Holy)},
                {54, d.getResistance(Element.Fire)}, {60, d.getResistance(Element.Holy)},
                {70, d.getCritical()}, {72, 11}, {74, 12}, {76, d.getMagicAttack()}};
        for (int[] f : fields) check("offset " + f[0], f[1], u16(b, f[0]));
        for (int i = 0; i < 19; i++) check("bonus " + i, i + 1, u16(b, 78 + 2 * i));
        check("last int", 0, b.getInt(116));
        check("walk speed", 2.8f, b.getFloat(62));
        on[0] = false;

        // the report of the client has the same layout
        byte[] same = new byte[120], other;
        b.get(same);
        other = same.clone();
        other[30]++;
        check("equal reports", "", StatReportRequest.compare(same, same));
        check("report difference", true, StatReportRequest.compare(same, other).startsWith("[offset 30:"));
    }

    // offsets as read by 00446B10 and 004454C0, struct at body offset 4
    static void enterPacket() {
        Player p = create(2, 150);
        p.setLevel((short) 40);
        p.setExp(ExpTable.getRequired(40) / 4);
        p.setJob2((byte) 7);
        p.setJob3((byte) 15);
        p.setJob4((byte) 23);
        p.setZed(123456);
        p.recalculate();
        ByteBuffer b = body(ByteBuffer.wrap(GamePacketCreator.getPlayerInfo(p).array()));
        int o = 4;
        check("id", 7, u16(b, o));
        check("name", (byte) 't', b.get(o + 2));
        check("job", (byte) 2, b.get(o + 22));
        check("gender", (byte) 1, b.get(o + 23));
        check("level", (byte) 40, b.get(o + 24));
        check("exp is a percentage", true, Math.abs(b.getFloat(o + 25) - 25) < 0.01);
        check("hp", p.getHp(), u16(b, o + 33));
        check("fuel", 1000, u16(b, o + 37));
        check("jobs", "7 15 23", b.get(o + 39) + " " + b.get(o + 40) + " " + b.get(o + 41));
        check("zed", 123456, b.getInt(o + 42));
        check("int", 14, u16(b, o + 612 + 4));
        check("max hp", p.getMaxHp(), u16(b, o + 612 + 16));
        check("bags follow the 0x2DC bytes", "1 1", b.get(o + 0x2DC) + " " + b.get(o + 0x2DC + 1));

        p.setLevel((short) 150);
        b = body(ByteBuffer.wrap(GamePacketCreator.getPlayerInfo(p).array()));
        check("level above 127", 150, b.get(o + 24) & 0xFF);

        EndianWriter w = new EndianWriter();
        LoginPacketCreator.encodePlayerSelect(w, p);
        check("character select struct", 132, w.length());
    }

    static void levels() {
        for (int l = 2; l < ExpTable.MaxLevel; l++) check("exp table grows", true, ExpTable.getRequired(l) > ExpTable.getRequired(l - 1));

        Player p = create(1, 1);
        long need = ExpTable.getRequired(1);
        PlayerGains.gainExp(p, need - 1);
        TestUser u = (TestUser) p.getUser();
        ByteBuffer b = u.take(50, 12);
        check("still level 1", 1, u16(b, 0));
        check("gained", (int) need - 1, b.getInt(2));
        check("percent", ExpTable.getPercent(p), b.getFloat(6));
        check("no other packets", 1, u.sent.size());

        u.sent.clear();
        PlayerGains.gainExp(p, 1 + ExpTable.getRequired(2) + 3);
        b = u.take(50, 12);
        check("two levels at once", 3, u16(b, 0));
        check("rest", 3L, p.getExp());
        check("stat points", 10, p.getStatPoints());
        check("skill points", 4, p.getSkillPoints());
        check("max hp grows", true, p.getMaxHp() > 50);
        check("healed", p.getMaxHp(), u16(u.take(58, 6), 0));
        check("stats", 10, u16(u.take(59, 120), 72));
        check("effect", 7, u16(u.take(62, 2), 0));

        PlayerGains.gainExp(p, -1000);
        check("exp lost", 0L, p.getExp());
        check("level kept", 3, (int) p.getLevel());
        PlayerGains.gainExp(p, Long.MAX_VALUE);
        PlayerGains.gainExp(p, Long.MAX_VALUE);
        check("max level", 150, (int) p.getLevel());
        check("points at max level", 149 * 5, p.getStatPoints());
        check("client agrees nothing is spent", 5 * p.getLevel() - 5, p.getStatPoints());
    }

    static void statPoints() throws Exception {
        Player p = create(1, 2);
        TestUser u = (TestUser) p.getUser();
        request(p, 67, (byte) 4);
        ByteBuffer b = u.take(67, 6);
        check("refused without points", (byte) 1, b.get(0));
        check("unchanged", 5, (int) p.getLuk());

        u.sent.clear();
        p.setStatPoints(1);
        request(p, 67, (byte) 4);
        b = u.take(67, 6);
        check("result", "0 4 6 0", b.get(0) + " " + b.get(1) + " " + u16(b, 2) + " " + u16(b, 4));
        check("luck in stats", 6, u16(u.take(59, 120), 8));
        u.sent.clear();
        request(p, 67, (byte) 6);
        request(p, 67, (byte) -1);
        check("invalid stats ignored", 0, u.sent.size());
        request(p, 67, (byte) 3);
        check("no second point", 17, (int) p.getVitality());

        check("reset", true, Progress.resetStats(p));
        check("points back", 5, p.getStatPoints());
        check("luck back", 5, (int) p.getLuk());
        check("nothing to reset", false, Progress.resetStats(p));
    }

    static void jobChange() throws Exception {
        for (int job = 1; job <= 4; job++) {
            Player p = create(job, 29);
            TestUser u = (TestUser) p.getUser();
            check("level 29", false, JobsFeature.offerJobChange(p, false));
            int choice = 2 * job + 4;
            request(p, 143, (byte) 1, (byte) choice, (byte) 0, (byte) 0, (byte) 0);
            check("not offered", (byte) 3, u.take(143, 1).get(0));
            check("no job", (byte) 0, p.getJob2());

            u.sent.clear();
            p.setLevel((short) 30);
            check("level 30", true, JobsFeature.offerJobChange(p, false));
            check("stage", (byte) 1, u.take(142, 1).get(0));
            request(p, 143, (byte) 1, (byte) (choice + 1), (byte) 0, (byte) 0, (byte) 0);
            check("wrong job", (byte) 2, u.take(143, 1).get(0));
            u.sent.clear();
            JobsFeature.offerJobChange(p, false);
            request(p, 143, (byte) 1, (byte) choice, (byte) 9, (byte) 9, (byte) 9); // garbage in the upper bytes
            check("changed", (byte) 0, u.take(143, 1).get(0));
            check("job 2", (byte) choice, p.getJob2());
            check("level 30 again", false, JobsFeature.offerJobChange(p, false));

            // what the client computes in 004C6290
            int third = choice < 11 ? choice + 8 : choice == 11 ? 20 : 19;
            p.setLevel((short) 80);
            check("level 80", true, JobsFeature.offerJobChange(p, false));
            request(p, 143, (byte) 2, (byte) third, (byte) 0, (byte) 0, (byte) 0);
            check("job 3", (byte) third, p.getJob3());
            check("level of the last one is unknown", false, JobsFeature.offerJobChange(p, false));
            check("forced", true, JobsFeature.offerJobChange(p, true));
            request(p, 143, (byte) 2, (byte) (third + 8), (byte) 0, (byte) 0, (byte) 0);
            check("job 4", (byte) (third + 8), p.getJob4());
            check("none left", false, JobsFeature.offerJobChange(p, true));
        }
        for (Commands.Command c : Commands.getCommands().values()) {
            c.handler.run(create(1, 10), new String[]{"20"});
        }
    }

    static void runScript(Connection con, String name) throws Exception {
        try (InputStreamReader r = new InputStreamReader(JobsFeatureTest.class.getClassLoader().getResourceAsStream(name))) {
            ScriptRunner.eval(con, r);
        }
    }

    static void database() throws Exception {
        try (Connection con = DriverManager.getConnection("jdbc:h2:mem:jobs", "root", "")) {
            runScript(con, "db/init.sql");
            try (Statement st = con.createStatement()) {
                st.execute("insert into users values (default, 'a', 'b')");
                // as saved by the previous version
                st.execute("insert into players (account_id, username, hair, eyes, gender, job, level, str, dex, `int`, luk, vitality, wisdom)" +
                        " values (1, 'old', 1, 25, 1, 1, 10, 13, 9, 3, 5, 17, 5)");
            }
            for (int i = 0; i < 2; i++) {
                // loading and saving a player uses the tables of every feature
                for (Feature feature : Features.getFeatures()) {
                    for (String s : feature.migrations()) runScript(con, s);
                }
            }
            con.setAutoCommit(false);
            Player p = load(con);
            check("old character gets points", 45, p.getStatPoints());
            check("old character gets skill points", 18, p.getSkillPoints());
            check("full hp", p.getMaxHp(), p.getHp());

            p.setLevel((short) 150);
            p.setExp(5000000000L);
            p.setJob2((byte) 6);
            p.setJob3((byte) 14);
            p.setStatPoints(3);
            Skills.changeSkillPoints(p, 4 - p.getSkillPoints());
            p.setHp(33);
            p.setMp(22);
            p.save(con);
            p.save(con);
            p = load(con);
            check("saved", "150 5000000000 6 14 0 3 4 33 22", p.getLevel() + " " + p.getExp() + " " + p.getJob2() + " " + p.getJob3() + " "
                    + p.getJob4() + " " + p.getStatPoints() + " " + p.getSkillPoints() + " " + p.getHp() + " " + p.getMp());
        }
    }

    static Player load(Connection con) throws Exception {
        try (PreparedStatement ps = con.prepareStatement("select * from players"); ResultSet rs = ps.executeQuery()) {
            rs.next();
            Player p = new Player();
            p.load(con, rs);
            return p;
        }
    }

    static void concurrency() throws Exception {
        Player p = create(1, 1);
        p.setStatPoints(1000);
        Thread[] threads = new Thread[8];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                for (int j = 0; j < 500; j++) Progress.spendStatPoint(p, Stat.Strength);
            });
            threads[i].start();
        }
        for (Thread t : threads) t.join();
        check("points spent once", 1013, (int) p.getStr());
        check("no points left", 0, p.getStatPoints());
    }
}
