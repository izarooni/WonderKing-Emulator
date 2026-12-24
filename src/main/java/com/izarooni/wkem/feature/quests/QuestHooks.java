package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.life.Player;
import org.slf4j.LoggerFactory;

/**
 * Parts of quests which belong to other features. Replace with {@link QuestProgress#setHooks(QuestHooks)}
 */
public interface QuestHooks {

    /**
     * Quests ask for jobs 1 to 4, or for the 5 to 12 of the first advancement
     */
    default boolean hasJob(Player player, int job) {
        return player.getJob() == job;
    }

    default void gainSkillPoints(Player player, int points) {
        LoggerFactory.getLogger(QuestHooks.class).warn("{} was not given {} skill points", player, points);
    }

    /**
     * Called after a quest which leads to a job advancement is completed
     *
     * @param tier 1 or 2
     */
    default void advanceJob(Player player, int tier) {
        LoggerFactory.getLogger(QuestHooks.class).warn("{} was not offered job advancement {}", player, tier);
    }
}
