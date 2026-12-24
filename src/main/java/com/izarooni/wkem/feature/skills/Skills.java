package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.server.world.Map;
import org.apache.mina.core.session.IoSession;

import java.util.Collections;
import java.util.WeakHashMap;
import java.util.function.Function;

/**
 * Entry point for the other features
 */
public class Skills {

    /** milliseconds; the client counts frames and packets don't arrive evenly */
    static final long CooldownTolerance = 500;

    private static final java.util.Map<Player, SkillBook> books = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile Function<Player, int[]> jobs = p -> new int[]{p.getJob()};

    private Skills() {
    }

    static SkillBook getBook(Player player) {
        return books.computeIfAbsent(player, p -> new SkillBook());
    }

    /**
     * Players keep the skills of all their jobs [004519F0], but {@link Player} only has the first one
     *
     * @param provider gives every job number of a player
     */
    public static void setJobProvider(Function<Player, int[]> provider) {
        jobs = provider;
    }

    //region skill points and learning
    public static int getSkillPoints(Player player) {
        return getBook(player).getSkillPoints();
    }

    /**
     * Also tells the client
     */
    public static void addSkillPoints(Player player, int delta) {
        send(player, SkillPacketCreator.getSkillPoints(getBook(player).addSkillPoints(delta)));
    }

    /**
     * For callers that send all stats anyway
     */
    public static void changeSkillPoints(Player player, int delta) {
        getBook(player).addSkillPoints(delta);
    }

    /**
     * @return 0 if the skill isn't learned
     */
    public static int getSkillLevel(Player player, int skillID) {
        return getBook(player).getLevel(skillID);
    }

    /**
     * What the client checks before it sends the request [00606480], and also the job because it doesn't
     *
     * @return null if the next level can be learned, otherwise the reason
     */
    static String checkLearn(Player player, TemplateSkill t) {
        SkillBook book = getBook(player);
        if (t == null || !t.isLearnable()) return "not a learnable skill";
        if (!hasJob(player, t)) return "requires job " + t.classNo;
        int level = book.getLevel(t.id);
        if (level >= t.maxLevel) return "already at the maximum level";
        if (player.getLevel() < t.requiredLevel[level]) return "requires level " + t.requiredLevel[level];
        for (int i = 0; i < t.requiredSkills.length; i++) {
            if (t.requiredSkills[i] != 0 && book.getLevel(t.requiredSkills[i]) < t.requiredSkillLevels[i]) {
                return "requires level " + t.requiredSkillLevels[i] + " of skill " + t.requiredSkills[i];
            }
        }
        if (!hasWeapon(player, t)) return "requires an equipped item of type " + t.weaponType;
        if (book.getSkillPoints() < t.skillPointCost[level]) return "not enough skill points";
        if (player.getZed() < t.zedCost[level]) return "not enough money";
        return null;
    }

    /**
     * Raise a skill by one level, paying for it
     *
     * @return the new level or 0
     */
    static int learn(Player player, TemplateSkill t) {
        if (t == null || !t.isLearnable()) return 0;
        SkillBook book = getBook(player);
        int level = book.getLevel(t.id);
        if (checkLearn(player, t) != null || level >= t.maxLevel) return 0;

        int zed = t.zedCost[level];
        if (zed > 0 && !PlayerGains.gainZed(player, -zed)) return 0;
        // another request may have used the skill points in the meantime
        if (!book.raiseLevel(t, level)) {
            if (zed > 0) PlayerGains.gainZed(player, zed);
            return 0;
        }
        return level + 1;
    }

    public static boolean hasSkills(Player player) {
        return !getBook(player).getEntries().isEmpty();
    }

    /**
     * Forget every skill and get the skill points back
     */
    public static void resetSkills(Player player) {
        SkillBook book = getBook(player);
        for (SkillBook.Buff b : book.getBuffs()) SkillEffects.end(player, b.template.id);
        SkillBook.Hotkey[] hotkeys = book.getHotkeys();
        for (int slot = 0; slot < hotkeys.length; slot++) {
            if (hotkeys[slot] != null && hotkeys[slot].type == SkillBook.HotkeySkill) {
                book.setHotkey(slot, null);
                send(player, SkillPacketCreator.getHotkeyCleared(slot));
            }
        }
        int points = book.reset();
        send(player, SkillPacketCreator.getSkillsCleared());
        addSkillPoints(player, points);
        refreshStats(player);
    }

    static boolean hasJob(Player player, TemplateSkill t) {
        if (t.classNo == 0) return true;
        for (int job : jobs.apply(player)) {
            if (job == t.classNo) return true;
        }
        return false;
    }

    // [005F9530]
    static boolean hasWeapon(Player player, TemplateSkill t) {
        if (t.weaponType == 0 || t.weaponType == TemplateSkill.AnyWeapon) return true;
        return player.getStorage().get(StorageType.Equipped)
                .findItem(i -> i.getTemplate() != null && i.getTemplate().itemTypeId == t.weaponType)
                .findAny().isPresent();
    }
    //endregion

    //region casting

    /**
     * The skill's level if the player may use it. Basic attacks don't have to be learned
     *
     * @return 0 if the player can't use the skill
     */
    static int getUsableLevel(Player player, TemplateSkill t) {
        if (t == null || t.owner != 0 || t.kind == TemplateSkill.Passive) return 0;
        int level = getSkillLevel(player, t.id);
        if (level == 0 && t.kind == TemplateSkill.BasicAttack && t.skillPointCost[0] == 0 && hasJob(player, t)) return 1;
        return level;
    }

    /**
     * Pay for a skill and start its cooldown
     *
     * @return false, changing nothing, if the player can't use the skill now
     */
    static boolean startCast(Player player, TemplateSkill t, int level) {
        if (level < 1 || level > getUsableLevel(player, t) || !hasWeapon(player, t)) return false;
        SkillBook book = getBook(player);
        int hpCost = Math.max(0, t.hpCost[level - 1]), mpCost = Math.max(0, t.mpCost[level - 1]);
        synchronized (player) {
            // the cost in health can't kill
            if (player.getHp() <= hpCost || player.getMp() < mpCost) return false;
            if (!book.startCast(t, level, System.currentTimeMillis(), CooldownTolerance)) return false;
            player.setHp(player.getHp() - hpCost);
            player.setMp(player.getMp() - mpCost);
        }
        if (hpCost > 0 || mpCost > 0) send(player, GamePacketCreator.getPlayerHpMp(player));
        return true;
    }

    /**
     * For validating hits: the client reports the damage of a skill some time after it was cast
     *
     * @return the level the skill was cast with, or 0 if it wasn't within the time
     */
    public static int getRecentCast(Player player, int skillID, long milliseconds) {
        SkillBook.Cast cast = getBook(player).getCast(skillID);
        return cast == null || System.currentTimeMillis() - cast.time > milliseconds ? 0 : cast.level;
    }
    //endregion

    //region stats

    /**
     * Adds passive skills and buffs to the stats while they are calculated
     */
    static void applyBonuses(Player player, DynamicStats stats) {
        SkillBook book = getBook(player);
        SkillBonuses bonuses = new SkillBonuses(stats);
        for (SkillBook.Entry e : book.getEntries()) {
            TemplateSkill t = SkillFactory.get(e.skillID);
            if (SkillBonuses.isPassiveBonus(t) && hasWeapon(player, t)) bonuses.add(t, e.level, false);
        }
        for (SkillBook.Buff b : book.getBuffs()) bonuses.add(b.template, b.level, true);
    }

    public static float getWalkSpeed(Player player) {
        return player.getDynamicStats().getWalkSpeed();
    }

    static void refreshStats(Player player) {
        player.recalculate();
        send(player, GamePacketCreator.getPlayerUpdateLocalStats(player));
    }
    //endregion

    static void send(Player player, EndianWriter w) {
        User user = player.getUser();
        IoSession session = user == null ? null : user.getSession(); // null once disconnected
        if (session != null) session.write(w);
    }

    static void broadcast(Map map, EndianWriter w) {
        if (map == null) return;
        for (Player p : map.getPlayers().values()) send(p, w);
    }
}
