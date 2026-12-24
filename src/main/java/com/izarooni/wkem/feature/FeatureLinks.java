package com.izarooni.wkem.feature;

import com.izarooni.wkem.feature.inventory.EquipRules;
import com.izarooni.wkem.feature.inventory.ItemUse;
import com.izarooni.wkem.feature.jobs.Progress;
import com.izarooni.wkem.feature.portals.PortalKeys;
import com.izarooni.wkem.feature.skills.SkillEffects;
import com.izarooni.wkem.feature.skills.Skills;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;

/**
 * Where features meet, so that they don't have to know each other
 */
class FeatureLinks {

    private FeatureLinks() {
    }

    /**
     * After {@link Feature#init()} of every feature
     */
    static void connect() {
        connectJobs();
        connectItems();
    }

    private static int[] getJobs(Player player) {
        return new int[]{player.getJob(), player.getJob2(), player.getJob3(), player.getJob4()};
    }

    private static void connectJobs() {
        EquipRules.jobs = FeatureLinks::getJobs;
        Skills.setJobProvider(FeatureLinks::getJobs);
    }

    private static void connectItems() {
        for (short key : PortalKeys.getKeys()) {
            ItemUse.registerItem(key, (player, item) -> {
                PortalKeys.onItemUsed(player, item.getId());
                return true;
            });
        }
        // buffs; other types refer to skills as well, e.g. monster cards, but do something else when used
        ItemUse.fallback = (player, item) -> {
            long type = item.getTemplate().itemTypeId;
            if (type != Item.Type.Consumable.Id && type != Item.Type.Consumable_Buff.Id && type != Item.Type.Consumable_Heal.Id) return false;
            return SkillEffects.apply(player, player, (int) item.getTemplate().skillID, 1);
        };
        ItemUse.registerType(Item.Type.Stat_Reset, (player, item) -> Progress.resetStats(player));
    }
}
