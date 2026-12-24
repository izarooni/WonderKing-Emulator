package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * Spend skill points on the next level of a skill [00606A90]
 */
public class SkillLearnRequest extends PacketRequest {

    private int skillID;

    @Override
    public boolean process(EndianReader reader) {
        skillID = reader.readShort() & 0xFFFF;
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        TemplateSkill t = SkillFactory.get(skillID);
        int level = Skills.learn(player, t);
        if (level == 0) {
            getLogger().info("{} can't learn skill {}: {}", player.getUsername(), skillID, Skills.checkLearn(player, t));
            Skills.send(player, SkillPacketCreator.getFailed(PacketOperations.Skill_Point));
            return;
        }
        Skills.send(player, SkillPacketCreator.getSkillLearned(skillID, level, Skills.getSkillPoints(player)));
        if (t.kind == TemplateSkill.Passive) Skills.refreshStats(player);
    }
}
