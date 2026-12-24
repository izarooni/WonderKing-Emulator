package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.life.Player;

/**
 * A character has up to four jobs, one for each tier. Names are those of the character window [00541CB0]
 */
public class Jobs {

    private static final String[] names = {
            "None",
            "Swordsman", "Mage", "Thief", "Scout",
            "Warrior", "Knight", "Priest", "Wizard", "Rogue", "Ninja", "Archer", "Gunner",
            "Berserker", "Paladin", "Saint", "Warlock", "Knave", "Assassin", "Gunslinger", "Ranger",
            "Juggernaut", "Temple Knight", "Exorcist", "Necromancer", "Raider", "Nightstalker", "Sharpshooter", "Beast Keeper"
    };

    private Jobs() {
    }

    public static String getName(int job) {
        return job < 0 || job >= names.length ? "Unknown" : names[job];
    }

    /**
     * @return 1 to 3, the advancement the player has to do next, or 0 if there are none left
     */
    public static int getNextStage(Player player) {
        if (player.getJob2() == 0) return 1;
        if (player.getJob3() == 0) return 2;
        if (player.getJob4() == 0) return 3;
        return 0;
    }

    /**
     * First: string 2025 "[..] for the first advancement when you reach level 30!", also the lowest level of
     * any equipment for jobs 5 to 12. Second: lowest level of any equipment for jobs 13 to 20.
     *
     * @return -1 for the third: nothing in the client data uses jobs 21 to 28
     */
    public static int getRequiredLevel(int stage) {
        return stage == 1 ? 30 : stage == 2 ? 80 : -1;
    }

    /**
     * The first advancement is a choice of two [00556400], the others follow from the previous job [004C6290]
     */
    public static boolean isValidChoice(Player player, int stage, int job) {
        switch (stage) {
            case 1:
                return player.getJob() >= 1 && player.getJob() <= 4
                        && (job == 2 * player.getJob() + 3 || job == 2 * player.getJob() + 4);
            case 2:
                return job > 0 && job == getThirdJob(player.getJob2());
            case 3:
                return player.getJob3() > 0 && job == player.getJob3() + 8;
            default:
                return false;
        }
    }

    // [004C6290] the last two are swapped
    static int getThirdJob(int job2) {
        if (job2 >= 5 && job2 <= 10) return job2 + 8;
        if (job2 == 11) return 20;
        if (job2 == 12) return 19;
        return 0;
    }

    /**
     * Level, gender and job requirements of an item [005A7190]
     */
    public static boolean canEquip(Player player, int itemID) {
        ItemStats t = ItemStats.get(itemID);
        int[] jobs = {player.getJob(), player.getJob2(), player.getJob3(), player.getJob4()};
        for (int i = 0; i < jobs.length; i++) {
            if (t.jobs[i] != 0 && t.jobs[i] != jobs[i]) return false;
        }
        return t.level <= player.getLevel() && (t.gender == 0 || t.gender == player.getGender());
    }
}
