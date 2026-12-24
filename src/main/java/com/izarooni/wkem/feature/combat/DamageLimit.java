package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.Element;

import java.util.Map;
import java.util.function.ToIntBiFunction;

/**
 * An upper bound for reported damage, not the exact result of the client's formula
 */
public class DamageLimit {

    private static final int BreakableDamageItem = 436; // [00453840]
    private static final int ArrowSlack = 100; // arrows and stones add their own attack [0044D090]

    /**
     * Level of a skill a player has learned. Until this is set, any level found in the skill data is accepted.
     */
    private static volatile ToIntBiFunction<Player, Integer> skillLevels;

    /**
     * Highest damage of a skill according to the feature that owns skills
     */
    public interface SkillLimit {
        int getMaxDamage(Player player, int skillID, int level);
    }

    private static volatile SkillLimit skillLimit = (player, skillID, level) -> 0;

    private DamageLimit() {
    }

    public static void setSkillLevels(ToIntBiFunction<Player, Integer> lookup) {
        skillLevels = lookup;
    }

    public static void setSkillLimit(SkillLimit limit) {
        skillLimit = limit;
    }

    /**
     * @param level as sent by the client: 0 for basic attacks, otherwise the skill's level
     * @return 0 if the player can't have used this skill
     */
    static int of(Player player, Npc npc, int skillID, int level) {
        SkillDamageData skill = SkillDamageData.get(skillID);
        if (skill == null || level < 0 || level > SkillDamageData.MaxLevel) return 0;
        if (skill.isBasicAttack() != (level == 0)) return 0;
        ToIntBiFunction<Player, Integer> lookup = skillLevels;
        if (level > 0 && lookup != null && level > lookup.applyAsInt(player, skillID)) return 0;

        DynamicStats stats = player.getDynamicStats();
        long attack = Math.max(stats.getMaxWeaponAttack(), stats.getMaxRangeAttack());
        for (Element e : Element.values()) {
            attack = Math.max(attack, stats.getDamage(e) + stats.getMaxWeaponAttack());
        }
        // depending on the skill this is either a percentage of the attack or the damage itself [0044C590] [0044CB00]
        int bonus = level == 0 ? 0 : skill.getDamage(level);
        long max = attack + attack * bonus / 100 + bonus;
        if (level > 0) max += stats.getMagicAttack() / 5;
        if (player.getJob() > 2) max += ArrowSlack;
        NpcCombatData data = NpcCombatData.get(npc.getTemplate().id);
        if (data != null) max += data.weakness;
        // 1.5 and a bonus from passive skills for criticals, then up to 1.8 with a bomb item [00453840]
        max = max * 27 / 10 + getCriticalBonus(player, lookup) * 9L / 5 + 10;

        if (data != null && data.type == NpcCombatData.TypeBreakable) {
            TemplateItem item = ItemFactory.getBaseItem((short) BreakableDamageItem);
            if (item != null) max = Math.max(max, (item.maxAttack + 1) * 2);
        }
        // both are upper bounds that leave out something different, so only refuse what is above both
        max = Math.max(max, skillLimit.getMaxDamage(player, skillID, Math.max(1, level)));
        return (int) Math.min(max, 0xFFFF);
    }

    private static int getCriticalBonus(Player player, ToIntBiFunction<Player, Integer> lookup) {
        if (lookup == null) return 0;
        int bonus = 0;
        for (Map.Entry<Integer, SkillDamageData> e : SkillDamageData.getCriticalSkills().entrySet()) {
            int level = Math.min(SkillDamageData.MaxLevel, lookup.applyAsInt(player, e.getKey()));
            if (level > 0) bonus = Math.max(bonus, e.getValue().getCriticalBonus(level));
        }
        return bonus;
    }
}
