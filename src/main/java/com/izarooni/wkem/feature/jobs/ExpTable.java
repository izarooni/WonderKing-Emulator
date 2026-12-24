package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.life.Player;

/**
 * Experience needed for each level.
 * <p>
 * The original table was only on the server: the client is sent a percentage and displays that [00440AC0] [004FACA0].
 * TODO placeholder curve; about 8 + level^2 / 10 kills of a monster of the player's level,
 * from the median exp of the monsters in basenpcstatdata.dat
 */
public class ExpTable {

    // assumption: highest level requirement of any item in baseitemdata.dat. The only limit found in the client is
    // for portals to maps 58 and 59, "Exceeded the maximum level" from level 200 [006409F0]
    public static final int MaxLevel = 150;

    private static final int[][] MonsterExp = { // level, exp
            {1, 2}, {5, 5}, {10, 10}, {15, 30}, {20, 110}, {30, 235}, {40, 340}, {50, 550},
            {60, 920}, {70, 1150}, {80, 1590}, {90, 1780}, {100, 1880}, {110, 2230}, {130, 3000}, {150, 3800}
    };
    private static final long[] required = new long[MaxLevel + 1];

    static {
        for (int level = 1; level <= MaxLevel; level++) {
            int i = 1;
            while (MonsterExp[i][0] < level) i++;
            int[] a = MonsterExp[i - 1], b = MonsterExp[i];
            double exp = a[1] + (double) (b[1] - a[1]) * (level - a[0]) / (b[0] - a[0]);
            required[level] = Math.round(exp * (8 + level * level / 10.0));
        }
    }

    private ExpTable() {
    }

    /**
     * @return experience to get from the level to the next one
     */
    public static long getRequired(int level) {
        return required[Math.max(1, Math.min(MaxLevel, level))];
    }

    /**
     * @return 0 to 99.99, the client shows two decimals
     */
    public static float getPercent(Player player) {
        if (player.getLevel() >= MaxLevel) return 0;
        double p = 100d * player.getExp() / getRequired(player.getLevel());
        return (float) Math.max(0, Math.min(99.99, p));
    }
}
