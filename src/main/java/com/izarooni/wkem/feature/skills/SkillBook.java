package com.izarooni.wkem.feature.skills;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Skills, quick slots and active buffs of one player. Every method holds the lock of this object only for as long as it
 * runs and never calls out to other features, so it can be used while holding any other lock.
 */
class SkillBook {

    static final int HotkeyCount = 26;
    static final int MaxBuffs = 7; // [00468560]
    static final int KeyboardSize = 498;

    static final int HotkeyItem = 1, HotkeySkill = 2;

    static class Hotkey {
        final int type, id;

        Hotkey(int type, int id) {
            this.type = type;
            this.id = id;
        }
    }

    static class Buff {
        final TemplateSkill template;
        final int level;
        final long expires;
        long nextHpTick, nextMpTick; // only used by the thread that runs SkillEffects.update

        Buff(TemplateSkill template, int level, long now) {
            this.template = template;
            this.level = level;
            expires = now + template.duration[level - 1] * 1000L;
            nextHpTick = now + template.hpFluctuationTime[level - 1] * 1000L;
            nextMpTick = now + template.mpFluctuationTime[level - 1] * 1000L;
        }

        int getRemainingSeconds() {
            return (int) Math.max(0, (expires - System.currentTimeMillis() + 999) / 1000);
        }
    }

    static class Cast {
        final int level;
        final long time;
        private final Set<Integer> affected = new HashSet<>();

        Cast(int level, long time) {
            this.level = level;
            this.time = time;
        }
    }

    static class Entry {
        final int skillID, level;
        final long readyAt;

        Entry(int skillID, int level, long readyAt) {
            this.skillID = skillID;
            this.level = level;
            this.readyAt = readyAt;
        }

        int getCooldownSeconds() {
            return (int) Math.max(0, (readyAt - System.currentTimeMillis() + 999) / 1000);
        }
    }

    private final TreeMap<Integer, Integer> levels = new TreeMap<>();
    private final Map<Integer, Long> readyAt = new HashMap<>();
    private final Map<Integer, Cast> casts = new HashMap<>();
    private final Hotkey[] hotkeys = new Hotkey[HotkeyCount];
    private final List<Buff> buffs = new ArrayList<>(MaxBuffs);
    private int skillPoints;
    private byte[] keyboard;

    //region skills
    synchronized int getSkillPoints() {
        return skillPoints;
    }

    /**
     * The client shows skill points as an unsigned short
     */
    synchronized int addSkillPoints(int delta) {
        return skillPoints = (int) Math.max(0, Math.min(0xFFFF, (long) skillPoints + delta));
    }

    synchronized int getLevel(int skillID) {
        return levels.getOrDefault(skillID, 0);
    }

    synchronized void setLevel(int skillID, int level) {
        if (level < 1) levels.remove(skillID);
        else levels.put(skillID, level);
    }

    /**
     * @param level the level the caller validated the requirements of; nothing happens if it changed since
     */
    synchronized boolean raiseLevel(TemplateSkill t, int level) {
        int cost = t.skillPointCost[level];
        if (getLevel(t.id) != level || cost > skillPoints) return false;
        skillPoints -= cost;
        levels.put(t.id, level + 1);
        return true;
    }

    /**
     * Forget every skill
     *
     * @return the skill points that were spent
     */
    synchronized int reset() {
        int spent = 0;
        for (Map.Entry<Integer, Integer> e : levels.entrySet()) {
            TemplateSkill t = SkillFactory.get(e.getKey());
            for (int i = 0; i < e.getValue(); i++) spent += t.skillPointCost[i];
        }
        levels.clear();
        readyAt.clear();
        casts.clear();
        return spent;
    }

    synchronized List<Entry> getEntries() {
        List<Entry> list = new ArrayList<>(levels.size());
        levels.forEach((id, level) -> list.add(new Entry(id, level, readyAt.getOrDefault(id, 0L))));
        return list;
    }
    //endregion

    //region casting
    synchronized long getReadyAt(int skillID) {
        return readyAt.getOrDefault(skillID, 0L);
    }

    synchronized void setReadyAt(int skillID, long time) {
        readyAt.put(skillID, time);
    }

    synchronized void clearCooldowns() {
        readyAt.clear();
    }

    /**
     * @param tolerance milliseconds the client may be ahead by
     * @return false if the skill is on cooldown
     */
    synchronized boolean startCast(TemplateSkill t, int level, long now, long tolerance) {
        long ready = getReadyAt(t.id);
        if (ready - tolerance > now) return false;
        if (t.kind != TemplateSkill.BasicAttack && t.cooldown[level - 1] > 0) {
            // don't let the tolerance add up
            readyAt.put(t.id, Math.max(now, ready) + t.cooldown[level - 1] * 1000L);
        }
        casts.put(t.id, new Cast(level, now));
        return true;
    }

    synchronized Cast getCast(int skillID) {
        return casts.get(skillID);
    }

    /**
     * @return false if that cast already affected the target
     */
    synchronized boolean affect(Cast cast, int targetKey) {
        return cast.affected.add(targetKey);
    }
    //endregion

    //region quick slots
    synchronized Hotkey getHotkey(int slot) {
        return hotkeys[slot];
    }

    synchronized void setHotkey(int slot, Hotkey hotkey) {
        hotkeys[slot] = hotkey;
    }

    /**
     * @return false if the first slot isn't what the client thinks it is
     */
    synchronized boolean swapHotkeys(int src, int type, int id, int dst) {
        Hotkey hotkey = hotkeys[src];
        if (hotkey == null || hotkey.type != type || hotkey.id != id) return false;
        hotkeys[src] = hotkeys[dst];
        hotkeys[dst] = hotkey;
        return true;
    }

    synchronized Hotkey[] getHotkeys() {
        return Arrays.copyOf(hotkeys, hotkeys.length);
    }

    synchronized byte[] getKeyboard() {
        return keyboard;
    }

    synchronized void setKeyboard(byte[] keyboard) {
        this.keyboard = keyboard;
    }

    /**
     * @return false if no key is assigned to anything. Windows reports key 0 as held down, so the client would act as if
     * all of its shortcuts were being pressed
     */
    static boolean hasKeys(byte[] keyboard) {
        for (int i = KeyboardRequest.EntryCount * KeyboardRequest.EntrySize; i < keyboard.length; i++) {
            if (keyboard[i] != 0) return true;
        }
        return false;
    }
    //endregion

    //region buffs
    /**
     * @return false if there's no room
     */
    synchronized boolean putBuff(Buff buff) {
        Buff old = findBuff(buff.template.id);
        if (old == null && buffs.size() >= MaxBuffs) return false;
        if (old != null) buffs.set(buffs.indexOf(old), buff);
        else buffs.add(buff);
        return true;
    }

    synchronized Buff findBuff(int skillID) {
        for (Buff b : buffs) {
            if (b.template.id == skillID) return b;
        }
        return null;
    }

    synchronized Buff removeBuff(int skillID) {
        Buff buff = findBuff(skillID);
        if (buff != null) buffs.remove(buff);
        return buff;
    }

    /**
     * @return false if the buff was removed or replaced already
     */
    synchronized boolean removeBuff(Buff buff) {
        return buffs.remove(buff);
    }

    synchronized List<Buff> getBuffs() {
        return new ArrayList<>(buffs);
    }
    //endregion
}
