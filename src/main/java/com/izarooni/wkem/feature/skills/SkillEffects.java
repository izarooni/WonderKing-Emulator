package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.server.world.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Iterator;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiPredicate;

/**
 * Buffs, healing and effects on npcs
 */
public class SkillEffects {

    private static final Logger LOGGER = LoggerFactory.getLogger(SkillEffects.class);

    /** milliseconds between two calls of {@link #update()} */
    static final long UpdateInterval = 500;
    private static final int HealMastery = 674;

    private static class NpcEffect {
        final Map map;
        final Npc npc;
        final TemplateSkill template;
        final int level;
        final long expires;

        NpcEffect(Map map, Npc npc, TemplateSkill template, int level, long expires) {
            this.map = map;
            this.npc = npc;
            this.template = template;
            this.level = level;
            this.expires = expires;
        }
    }

    private static final Set<Player> buffed = ConcurrentHashMap.newKeySet();
    private static final Queue<NpcEffect> npcEffects = new ConcurrentLinkedQueue<>();
    private static volatile BiPredicate<Player, Player> party = (a, b) -> false;

    private SkillEffects() {
    }

    /**
     * Without one, buffs and healing only work on oneself
     *
     * @param predicate if two players are in the same party
     */
    public static void setPartyPredicate(BiPredicate<Player, Player> predicate) {
        party = predicate;
    }

    static boolean canAffect(Player caster, Player target, TemplateSkill t) {
        if (caster == target) return true;
        return t.target != 0 && caster.getMap() == target.getMap() && party.test(caster, target);
    }

    /**
     * Apply the buff or healing of a skill, whoever or whatever causes it. The caller checks if it's allowed.
     *
     * @param caster may be the target
     * @return false, changing nothing, if the skill does neither or the target is dead or has too many buffs
     */
    public static boolean apply(Player caster, Player target, int skillID, int level) {
        TemplateSkill t = SkillFactory.get(skillID);
        if (t == null || level < 1 || level > Math.max(1, t.maxLevel) || t.effectType == TemplateSkill.MovesTarget) return false;
        int i = level - 1;
        boolean buff = t.effectKind == TemplateSkill.Buff && t.duration[i] > 0;
        boolean heals = t.heal[i] > 0 || t.healMp[i] > 0;
        if (!buff && !heals) return false;

        SkillBook book = Skills.getBook(target);
        synchronized (target) {
            if (target.getHp() < 1) return false;
            if (buff && !book.putBuff(new SkillBook.Buff(t, level, System.currentTimeMillis()))) return false;
        }
        if (buff) {
            buffed.add(target);
            target.recalculate();
        }
        // the stats of the client don't change with this, except the evasion of 591 while it is cast [0047C700]
        Skills.broadcast(target.getMap(), SkillPacketCreator.getPlayerSkillEffect(caster, target, skillID, level));
        if (buff) Skills.send(target, GamePacketCreator.getPlayerUpdateLocalStats(target));
        if (heals) {
            int hp = t.heal[i];
            int mastery = Skills.getSkillLevel(caster, HealMastery);
            if (hp > 0 && mastery > 0) hp += SkillFactory.get(HealMastery).heal[mastery - 1];
            recover(target, hp, t.healMp[i]);
        }
        return true;
    }

    /**
     * @return false if the buff ended already
     */
    public static boolean end(Player player, int skillID) {
        SkillBook.Buff buff = Skills.getBook(player).removeBuff(skillID);
        if (buff == null) return false;
        announceEnd(player, buff);
        return true;
    }

    private static void announceEnd(Player player, SkillBook.Buff buff) {
        player.recalculate();
        Skills.broadcast(player.getMap(), SkillPacketCreator.getSkillEffectEnd(SkillPacketCreator.TargetPlayer, player.getId(),
                buff.template.id, Skills.getWalkSpeed(player), player.getDynamicStats().getJumpSpeed()));
        Skills.send(player, GamePacketCreator.getPlayerUpdateLocalStats(player));
    }

    private static void recover(Player player, int hp, int mp) {
        synchronized (player) {
            if (player.getHp() < 1) return;
            // effects that drain health can't kill
            player.setHp((int) Math.max(1, Math.min(player.getMaxHp(), (long) player.getHp() + hp)));
            player.setMp((int) Math.max(0, Math.min(player.getMaxMp(), (long) player.getMp() + mp)));
        }
        Skills.send(player, GamePacketCreator.getPlayerHpMp(player));
    }

    /**
     * Slow or stun an npc, if the skill does and by the chance it has
     *
     * @return if the npc was affected
     */
    static boolean applyToNpc(Player caster, Npc npc, TemplateSkill t, int level) {
        Map map = caster.getMap();
        int i = level - 1;
        if (map == null || t.effectKind != TemplateSkill.Debuff || t.duration[i] < 1 || npc.getHp() < 1) return false;
        if (ThreadLocalRandom.current().nextInt(100) >= t.chance[i]) return false;

        long expires = System.currentTimeMillis() + t.duration[i] * 1000L;
        npcEffects.removeIf(e -> e.npc == npc && e.template == t);
        npcEffects.add(new NpcEffect(map, npc, t, level, expires));
        Skills.broadcast(map, SkillPacketCreator.getSkillEffect(SkillPacketCreator.TargetNpc, caster.getId(), npc.getObjectID(),
                t.id, level, npc.getLocation().getX(), npc.getLocation().getY(), getWalkSpeed(npc), npc.getVelocity().y));
        return true;
    }

    /**
     * @return the speed of an npc after the effects on it; 0 if it's stunned
     */
    public static float getWalkSpeed(Npc npc) {
        float base = npc.getVelocity().x, speed = base;
        for (NpcEffect e : npcEffects) {
            if (e.npc == npc) speed += SkillBonuses.getSpeed(base, e.template, e.level);
        }
        return Math.max(0, speed);
    }

    /**
     * Run periodically by one thread at a time; ends effects and applies those that change health over time
     */
    static void update() {
        long now = System.currentTimeMillis();
        for (Player player : buffed) {
            try {
                update(player, now);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to update the buffs of {}", player, e);
            }
        }
        for (Iterator<NpcEffect> it = npcEffects.iterator(); it.hasNext(); ) {
            NpcEffect e = it.next();
            if (e.expires > now) continue;
            it.remove();
            try {
                Skills.broadcast(e.map, SkillPacketCreator.getSkillEffectEnd(SkillPacketCreator.TargetNpc, e.npc.getObjectID(),
                        e.template.id, getWalkSpeed(e.npc), e.npc.getVelocity().y));
            } catch (RuntimeException ex) {
                // would stop the periodic task
                LOGGER.error("Failed to end skill {} of an npc", e.template.id, ex);
            }
        }
    }

    private static void update(Player player, long now) {
        SkillBook book = Skills.getBook(player);
        if (player.getUser() == null || player.getUser().getSession() == null) {
            buffed.remove(player);
            return;
        }
        for (SkillBook.Buff buff : book.getBuffs()) {
            if (buff.expires <= now) {
                if (book.removeBuff(buff)) announceEnd(player, buff);
                continue;
            }
            int i = buff.level - 1, hp = 0, mp = 0;
            TemplateSkill t = buff.template;
            if (t.hpFluctuation[i] != 0 && t.hpFluctuationTime[i] > 0 && buff.nextHpTick <= now) {
                hp = t.hpFluctuation[i];
                buff.nextHpTick += t.hpFluctuationTime[i] * 1000L;
            }
            if (t.mpFluctuation[i] != 0 && t.mpFluctuationTime[i] > 0 && buff.nextMpTick <= now) {
                mp = t.mpFluctuation[i];
                buff.nextMpTick += t.mpFluctuationTime[i] * 1000L;
            }
            if (hp != 0 || mp != 0) recover(player, hp, mp);
        }
        if (book.getBuffs().isEmpty()) {
            buffed.remove(player);
            // one may have been added between the two lines above
            if (!book.getBuffs().isEmpty()) buffed.add(player);
        }
    }
}
