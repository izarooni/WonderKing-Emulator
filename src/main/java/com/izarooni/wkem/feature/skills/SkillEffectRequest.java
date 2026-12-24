package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.server.world.Map;

/**
 * 18 bytes. Sent once for each player a skill is used on and for each npc hit by a skill with an effect; nothing happens
 * in the client until the server answers [00419390] [00452BC0]
 */
public class SkillEffectRequest extends PacketRequest {

    /** the effect is sent when the projectile or animation reaches the target */
    private static final long CastTimeout = 10000;
    /** a bit more than the size of the screen */
    private static final int MaxDistance = 1200;

    private int targetType, casterID, targetID, skillID;

    @Override
    public boolean process(EndianReader reader) {
        targetType = reader.readByte(); // 0 - 0: player, 1: npc, 2: pet or mount
        casterID = reader.readShort(); // 1
        targetID = reader.readShort() & 0xFFFF; // 3
        skillID = reader.readShort() & 0xFFFF; // 5
        // 7 - uint8 level, 8 - 3 shorts, 14 - int32 number of the attack

        Player player = getUser().getPlayer();
        return player != null && player.getMap() != null && player.getId() == casterID;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        Map map = player.getMap();
        TemplateSkill t = SkillFactory.get(skillID);
        if (map == null || Skills.getUsableLevel(player, t) == 0) return;

        if (targetType == SkillPacketCreator.TargetPlayer) {
            Player target = targetID == player.getId() ? player : map.getPlayers().get(targetID);
            if (target == null || t.effectKind == TemplateSkill.Debuff || !SkillEffects.canAffect(player, target, t)
                    || player.getLocation().distance(target.getLocation()) > MaxDistance) return;
            SkillBook.Cast cast = getCast(player, t);
            if (cast != null && Skills.getBook(player).affect(cast, targetID)) {
                SkillEffects.apply(player, target, skillID, cast.level);
            }
        } else if (targetType == SkillPacketCreator.TargetNpc) {
            Npc npc = map.getNpcs() == null ? null : map.getNpcs().get(targetID);
            if (npc == null || t.effectKind != TemplateSkill.Debuff
                    || player.getLocation().distance(npc.getLocation()) > MaxDistance) return;
            SkillBook.Cast cast = getCast(player, t);
            if (cast != null && Skills.getBook(player).affect(cast, 0x10000 | targetID)) {
                SkillEffects.applyToNpc(player, npc, t, cast.level);
            }
        }
    }

    private static SkillBook.Cast getCast(Player player, TemplateSkill t) {
        SkillBook book = Skills.getBook(player);
        if (Skills.getRecentCast(player, t.id, CastTimeout) == 0) {
            // not every skill is announced by Player_Skill_Attack, but every one has to be paid for
            if (t.effectKind == TemplateSkill.Debuff
                    || !Skills.startCast(player, t, Skills.getUsableLevel(player, t))) return null;
        }
        return book.getCast(t.id);
    }
}
