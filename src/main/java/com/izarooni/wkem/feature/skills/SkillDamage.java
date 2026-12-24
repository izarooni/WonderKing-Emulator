package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.Element;

/**
 * The client decides how much damage it deals [00453840]. These are upper bounds to check it against, not the formula of
 * the server.
 */
public class SkillDamage {

    /** if a skill has no limit of its own [00453840] */
    private static final int DefaultMaxTargets = 10;
    /** slot of the arrows, stars or bullets in use */
    private static final int AmmoSlot = 24;
    /** minimum elemental damage of {@link Player#encodeStats} */
    private static final int ElementBase = 7;
    /** items that make the next hit stronger, by up to 80% [0044E660] */
    private static final double StrongestHitItem = 1.8;

    private SkillDamage() {
    }

    /**
     * Highest damage one hit can have before the defense of the target, including a critical hit
     *
     * @param level level the skill was cast with
     * @return 0 if the skill doesn't deal damage
     */
    public static int getMaxDamage(Player player, int skillID, int level) {
        TemplateSkill t = SkillFactory.get(skillID);
        if (t == null || level < 1 || level > SkillFactory.LevelCount || t.kind == TemplateSkill.Passive) return 0;

        double damage = getMaxBaseDamage(player, t, level);
        if (damage <= 0) return 0;
        damage = damage * 1.5 + getCriticalDamage(player);
        return (int) Math.min(Integer.MAX_VALUE, Math.ceil(damage * StrongestHitItem));
    }

    // [0044C590] [0044CB00] [0044D090] [0044DCB0] by job; they differ in how much magic attack counts, mages have the most
    private static double getMaxBaseDamage(Player player, TemplateSkill t, int level) {
        DynamicStats stats = player.getDynamicStats();
        int i = level - 1;
        Element element = t.element >= 1 && t.element <= 4 ? Element.values()[t.element - 1] : null;

        double weapon = Math.max(stats.getMaxWeaponAttack(), stats.getMaxRangeAttack()) + getAmmoAttack(player);
        if (t.kind == TemplateSkill.BasicAttack) return weapon;

        int skill = element == null ? t.skillDamage[i] : t.elementSkillDamage[element.ordinal()][i];
        if (!t.isPercent(level)) return skill;

        double base = weapon;
        if (element != null) base += Math.max(ElementBase, stats.getDamage(element));
        return base + base * skill / 100 + 3 * stats.getMagicAttack() / 15.0;
    }

    private static int getAmmoAttack(Player player) {
        SkillBook.Hotkey ammo = Skills.getBook(player).getHotkey(AmmoSlot);
        TemplateItem item = ammo == null || ammo.type != SkillBook.HotkeyItem ? null : ItemFactory.getBaseItem((short) ammo.id);
        if (item == null) return 0;
        return (int) (Math.max(item.maxAttack, item.physicalDamage) + Math.max(0, item.minAttack));
    }

    /**
     * The client adds the bonus of the first skill that has one
     */
    private static int getCriticalDamage(Player player) {
        int highest = 0;
        for (SkillBook.Entry e : Skills.getBook(player).getEntries()) {
            highest = Math.max(highest, SkillFactory.get(e.skillID).criticalDamage[e.level - 1]);
        }
        return highest;
    }

    /**
     * How many npcs one cast can hit
     */
    public static int getMaxTargets(int skillID) {
        TemplateSkill t = SkillFactory.get(skillID);
        if (t == null || t.kind == TemplateSkill.Passive) return 0;
        return t.maxTargets > 0 ? t.maxTargets : DefaultMaxTargets;
    }
}
