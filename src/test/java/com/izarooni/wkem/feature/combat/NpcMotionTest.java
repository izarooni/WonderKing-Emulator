package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.io.DataReader;

/**
 * Run from the directory that contains the 'value' folder
 */
public class NpcMotionTest {

    private static int checks;

    private static void near(double expected, double actual, double tolerance, String what) {
        checks++;
        if (Math.abs(expected - actual) > tolerance) throw new AssertionError(what + ": expected " + expected + " but got " + actual);
    }

    public static void main(String[] args) throws Exception {
        DataReader.createCache();
        NpcCombatData.load();
        NpcCombatData npc = NpcCombatData.get(22); // distance 15 in 0.8 seconds
        near(15, npc.knockback, 0, "distance");
        near(0.8, npc.knockbackSeconds, 0.001, "seconds");
        long t = 1_000_000;

        // 15 / 48 + 2 per frame until the next step would be too far
        for (int[] c : new int[][]{{1, -1}, {1001, -1}, {10001, 1}, {11001, 1}, {0, 0}, {7, 0}, {1020, 0}, {10030, 0}}) {
            NpcMotion m = new NpcMotion(500, 0, 1000, t);
            m.push(npc, NpcMotion.getDirection(c[0]), t);
            near(500, m.getX(t), 0, "not yet");
            near(500 + c[1] * 13.875, m.getX(t + 200), 0.01, "pushed by " + c[0]);
            near(500 + c[1] * 13.875, m.getX(t + 5000), 0.01, "stays there");
        }

        NpcMotion m = new NpcMotion(500, 0, 1000, t);
        m.push(npc, 1, t);
        m.push(npc, 1, t + 300);
        near(513.875, m.getX(t + 1000), 0.01, "too soon for another full push");
        m.push(npc, 1, t + 2000);
        near(527.75, m.getX(t + 3000), 0.01, "second push");

        m = new NpcMotion(5, 0, 1000, t);
        m.push(npc, -1, t);
        near(0, m.getX(t + 1000), 0, "stays on its ground");

        // walking
        m = new NpcMotion(500, 0, 1000, t);
        m.walk(700, 1.5f, t);
        near(545, m.getX(t + 500), 1.6, "half a second");
        near(590, m.getX(t + 1000), 1.6, "one second");
        m.walk(400, 1.5f, t + 1000);
        near(500, m.getX(t + 2000), 1.6, "back");
        near(400, m.getX(t + 9000), 2.6, "arrived");
        near(400, m.getX(t + 90000), 2.6, "stopped");
        m = new NpcMotion(500, 0, 1000, t);
        m.walk(700, 0, t);
        near(500, m.getX(t + 5000), 0, "stunned");
        m = new NpcMotion(500, 0, 1000, t);
        for (int i = 0; i <= 1000; i++) {
            if (i == 0) m.walk(900, 1, t);
            m.getX(t + i);
        }
        near(560, m.getX(t + 1000), 1.1, "no rounding errors from many small updates");

        // a push interrupts walking
        m = new NpcMotion(500, 0, 1000, t);
        m.walk(900, 1, t);
        m.push(npc, -1, t + 500);
        near(530 - 13.875, m.getX(t + 1200), 1.1, "doesn't walk while pushed");
        near(530 - 13.875 + 60, m.getX(t + 500 + 783 + 1000), 1.6, "walks on");

        // death
        m = new NpcMotion(500, 0, 1000, t);
        m.walk(900, 1, t);
        m.die(t + 500);
        near(530, m.getX(t + 500), 1.1, "died while walking");
        near(530, m.getX(t + 5000), 1.1, "the dead don't walk");
        m = new NpcMotion(500, 0, 1000, t);
        m.walk(900, 1, t);
        m.push(npc, 1, t + 500);
        m.die(t + 500);
        near(530 + 13.875, m.getX(t + 500), 1.1, "the last push");
        System.out.println("OK, " + checks + " checks");
    }
}
