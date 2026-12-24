package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.feature.skills.Skills;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.Stat;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;

import java.util.function.Consumer;

/**
 * Levels, stat points and job changes. Everything that changes these holds the lock of the player.
 */
public class Progress {

    // [005E7EB0] the client says stats are already reset when the unused points are 5 * level - 5
    public static final int StatPointsPerLevel = 5;
    // string 1159: "The character receives 2 skill points after leveling up"
    public static final int SkillPointsPerLevel = 2;

    private static volatile Consumer<Player> levelListener = player -> {
    };

    private Progress() {
    }

    /**
     * @param listener called with the lock of the player
     */
    public static void setLevelListener(Consumer<Player> listener) {
        levelListener = listener;
    }

    private static void send(Player player, EndianWriter w) {
        if (player.getUser() != null) player.getUser().sendPacket(w);
    }

    /**
     * Recalculate and send all stats of the player to their client
     */
    public static void refresh(Player player) {
        synchronized (player) {
            player.recalculate();
            send(player, GamePacketCreator.getPlayerUpdateLocalStats(player));
        }
    }

    /**
     * @param exp may be negative; never takes a level away
     */
    public static void gainExp(Player player, long exp) {
        gainExp(player, exp, 0);
    }

    /**
     * @param bonus percentage that is already included in the experience, only to show it
     */
    public static void gainExp(Player player, long exp, int bonus) {
        if (exp == 0) return;
        synchronized (player) {
            int level = player.getLevel();
            if (level >= ExpTable.MaxLevel && exp > 0) return;

            long total = player.getExp();
            // saturate instead of overflowing
            total = exp > 0 && total > Long.MAX_VALUE - exp ? Long.MAX_VALUE : total + exp;
            total = Math.max(0, total);
            while (level < ExpTable.MaxLevel && total >= ExpTable.getRequired(level)) {
                total -= ExpTable.getRequired(level++);
            }
            if (level >= ExpTable.MaxLevel) total = 0;
            player.setExp(total);

            int shown = (int) Math.max(0, Math.min(Integer.MAX_VALUE, exp));
            if (level > player.getLevel()) addLevels(player, level - player.getLevel(), shown, bonus);
            else send(player, JobsPacketCreator.getExpLevel(player, shown, bonus));
        }
    }

    private static void addLevels(Player player, int levels, int shownExp, int bonus) {
        player.setLevel((short) (player.getLevel() + levels));
        player.setStatPoints(player.getStatPoints() + levels * StatPointsPerLevel);
        Skills.changeSkillPoints(player, levels * SkillPointsPerLevel);
        player.recalculate();
        // assumption, nothing in the client shows whether a level up heals
        if (player.getHp() > 0) {
            player.setHp(player.getMaxHp());
            player.setMp(player.getMaxMp());
        }

        send(player, JobsPacketCreator.getExpLevel(player, shownExp, bonus));
        send(player, GamePacketCreator.getPlayerUpdateLocalStats(player));
        // the client only takes the HP of the stat packet if sub_7D4EE0 returns true, otherwise it just limits its own [004C3330]
        send(player, JobsPacketCreator.getHpMp(player));
        if (player.getMap() != null) player.getMap().sendPacket(JobsPacketCreator.getLevelUpEffect(player));
        else send(player, JobsPacketCreator.getLevelUpEffect(player));
        levelListener.accept(player);
    }

    /**
     * Tell the client its HP and MP
     */
    public static void sendHpMp(Player player) {
        send(player, JobsPacketCreator.getHpMp(player));
    }

    /**
     * For testing. Lowering the level also resets stats, skills and skill points
     */
    static void setLevel(Player player, int level) {
        if (level < 1 || level > ExpTable.MaxLevel) throw new IllegalArgumentException("level must be 1 to " + ExpTable.MaxLevel);
        synchronized (player) {
            player.setExp(0);
            if (level > player.getLevel()) {
                addLevels(player, level - player.getLevel(), 0, 0);
                return;
            }
            player.setLevel((short) level);
            Skills.resetSkills(player);
            Skills.addSkillPoints(player, (level - 1) * SkillPointsPerLevel - Skills.getSkillPoints(player));
            send(player, JobsPacketCreator.getExpLevel(player, 0, 0));
            resetStats(player);
        }
    }

    /**
     * @return false, changing nothing, if there are no points to spend
     */
    public static boolean spendStatPoint(Player player, Stat stat) {
        synchronized (player) {
            int value = getRawStat(player, stat);
            if (player.getStatPoints() < 1 || value >= Short.MAX_VALUE) {
                send(player, JobsPacketCreator.getStatPointResult(1, stat, value, player.getStatPoints()));
                return false;
            }
            setRawStat(player, stat, value + 1);
            player.setStatPoints(player.getStatPoints() - 1);
            send(player, JobsPacketCreator.getStatPointResult(0, stat, value + 1, player.getStatPoints()));
            refresh(player);
            return true;
        }
    }

    /**
     * Back to the stats of a new character, returning every point; for the Stat_Reset items
     *
     * @return false, changing nothing, if there is nothing to reset [005E7EB0]
     */
    public static boolean resetStats(Player player) {
        synchronized (player) {
            int points = (player.getLevel() - 1) * StatPointsPerLevel;
            boolean changed = player.getStatPoints() != points;
            short[] base = BaseStats.get(player.getJob());
            for (Stat s : Stat.values()) {
                changed |= getRawStat(player, s) != base[s.ordinal()];
                setRawStat(player, s, base[s.ordinal()]);
            }
            player.setStatPoints(points);
            refresh(player);
            return changed;
        }
    }

    /**
     * For characters saved before stat points existed
     */
    static int getUnspentStatPoints(Player player) {
        int spent = 0;
        short[] base = BaseStats.get(player.getJob());
        for (Stat s : Stat.values()) spent += getRawStat(player, s) - base[s.ordinal()];
        return Math.max(0, (player.getLevel() - 1) * StatPointsPerLevel - Math.max(0, spent));
    }

    static int getRawStat(Player player, Stat stat) {
        switch (stat) {
            case Strength:
                return player.getStr();
            case Dexterity:
                return player.getDex();
            case Intelligence:
                return player.getInt();
            case Vitality:
                return player.getVitality();
            case Luck:
                return player.getLuk();
            default:
                return player.getWisdom();
        }
    }

    private static void setRawStat(Player player, Stat stat, int v) {
        short value = (short) v;
        switch (stat) {
            case Strength:
                player.setStr(value);
                break;
            case Dexterity:
                player.setDex(value);
                break;
            case Intelligence:
                player.setInt(value);
                break;
            case Vitality:
                player.setVitality(value);
                break;
            case Luck:
                player.setLuk(value);
                break;
            default:
                player.setWisdom(value);
        }
    }

    /**
     * @return a result of {@link JobsPacketCreator#getJobChangeResult(int)}
     */
    static int changeJob(Player player, int stage, int job) {
        synchronized (player) {
            if (stage != Jobs.getNextStage(player)) return JobsPacketCreator.JobChange_AlreadyChanged;
            if (!Jobs.isValidChoice(player, stage, job)) return JobsPacketCreator.JobChange_IncorrectJob;
            if (stage == 1) player.setJob2((byte) job);
            else if (stage == 2) player.setJob3((byte) job);
            else player.setJob4((byte) job);
            return JobsPacketCreator.JobChange_Ok;
        }
    }
}
