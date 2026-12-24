package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.List;

/**
 * Offsets are from the start of the body, after the opcode
 */
public class SkillPacketCreator {

    /** target types of Skill_Effect */
    static final int TargetPlayer = 0, TargetNpc = 1;

    private SkillPacketCreator() {
    }

    /**
     * Last part of the player info packet: 2 + (8 * skills) + (4 * quick slots) bytes [00446B10]
     */
    public static void encodeSkills(EndianWriter w, Player player) {
        SkillBook book = Skills.getBook(player);
        encodeSkillList(w, book);

        SkillBook.Hotkey[] hotkeys = book.getHotkeys();
        int count = 0;
        for (SkillBook.Hotkey h : hotkeys) if (h != null) count++;
        w.write(count);
        for (int slot = 0; slot < hotkeys.length; slot++) {
            if (hotkeys[slot] == null) continue;
            w.write(slot);
            w.write(hotkeys[slot].type);
            w.writeShort(hotkeys[slot].id);
        }
    }

    private static void encodeSkillList(EndianWriter w, SkillBook book) {
        List<SkillBook.Entry> entries = book.getEntries();
        w.write(entries.size());
        for (SkillBook.Entry e : entries) {
            w.writeShort(e.skillID);
            w.writeShort(e.level);
            w.writeInt(e.getCooldownSeconds());
        }
    }

    /**
     * Last 42 bytes of the struct that describes a player on the map [0044A790]
     */
    public static void encodeBuffs(EndianWriter w, Player player) {
        List<SkillBook.Buff> buffs = Skills.getBook(player).getBuffs();
        for (int i = 0; i < SkillBook.MaxBuffs; i++) w.writeShort(i < buffs.size() ? buffs.get(i).template.id : 0);
        for (int i = 0; i < SkillBook.MaxBuffs; i++) w.writeShort(i < buffs.size() ? buffs.get(i).level : 0);
        for (int i = 0; i < SkillBook.MaxBuffs; i++) w.writeShort(i < buffs.size() ? buffs.get(i).getRemainingSeconds() : 0);
    }

    // [004435F0]
    public static EndianWriter getSkillList(Player player) {
        EndianWriter w = new EndianWriter(128);
        w.writeShort(PacketOperations.Unk0x010F.Id);
        w.writeInt(0); // 0 - not used by the client
        encodeSkillList(w, Skills.getBook(player)); // 4
        return w;
    }

    // [004C4010]
    public static EndianWriter getSkillLearned(int skillID, int level, int skillPoints) {
        EndianWriter w = new EndianWriter(8);
        w.writeShort(PacketOperations.Skill_Point.Id);
        w.write(0); // 0
        w.writeShort(skillID); // 1
        w.write(level); // 3
        w.writeShort(skillPoints); // 4
        return w;
    }

    /**
     * Skill_Point, Equip_Arrows, Unequip_Arrows and Unk0x0046 begin with a byte that isn't 0 when refused
     */
    // [004C4010] [004C3D60] [004C3E40] [004C3F10]
    public static EndianWriter getFailed(PacketOperations op) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(op.Id);
        w.write(1);
        return w;
    }

    // [00441790]
    public static EndianWriter getSkillPoints(int skillPoints) {
        EndianWriter w = new EndianWriter(7);
        w.writeShort(PacketOperations.Dev_Command.Id);
        w.write(3); // 0
        w.writeInt(skillPoints); // 1
        return w;
    }

    // [00441790]
    public static EndianWriter getSkillsCleared() {
        EndianWriter w = new EndianWriter(7);
        w.writeShort(PacketOperations.Dev_Command.Id);
        w.write(10); // 0
        w.writeInt(0); // 1
        return w;
    }

    // [004C3D60]
    static EndianWriter getHotkeySet(int slot, SkillBook.Hotkey hotkey) {
        EndianWriter w = new EndianWriter(7);
        w.writeShort(PacketOperations.Equip_Arrows.Id);
        w.write(0); // 0
        w.write(slot); // 1
        w.writeShort(hotkey.id); // 2
        w.write(hotkey.type); // 4
        return w;
    }

    // [004C3E40]
    static EndianWriter getHotkeyCleared(int slot) {
        EndianWriter w = new EndianWriter(4);
        w.writeShort(PacketOperations.Unequip_Arrows.Id);
        w.write(0); // 0
        w.write(slot); // 1
        return w;
    }

    // [004C3F10]
    static EndianWriter getHotkeysSwapped(int slotA, SkillBook.Hotkey a, int slotB, SkillBook.Hotkey b) {
        EndianWriter w = new EndianWriter(11);
        w.writeShort(PacketOperations.Unk0x0046.Id);
        w.write(0); // 0
        w.write(slotA); // 1
        w.writeShort(a == null ? 0 : a.id); // 2
        w.write(a == null ? 0 : a.type); // 4
        w.write(slotB); // 5
        w.writeShort(b == null ? 0 : b.id); // 6
        w.write(b == null ? 0 : b.type); // 8
        return w;
    }

    /**
     * 84 entries of 5 bytes {unknown, type, uint16 id, quick slot or 16} and 78 bytes only the client understands
     */
    // [004CFEC0]
    static EndianWriter getKeyboard(byte[] keyboard, SkillBook.Hotkey[] hotkeys) {
        byte[] b = keyboard.clone();
        // the client also takes its quick slots from here, so they must not be older than those in the player info
        for (int i = 0; i < KeyboardRequest.EntryCount; i++) {
            int o = i * KeyboardRequest.EntrySize, slot = b[o + 4] & 0xFF;
            if (slot >= hotkeys.length || slot == KeyboardRequest.NoSlot) continue;
            SkillBook.Hotkey h = hotkeys[slot];
            b[o + 1] = (byte) (h == null ? 0 : h.type);
            b[o + 2] = (byte) (h == null ? 0 : h.id);
            b[o + 3] = (byte) (h == null ? 0 : h.id >> 8);
        }
        EndianWriter w = new EndianWriter(3 + b.length);
        w.writeShort(PacketOperations.Keyboard.Id);
        w.write(1); // 0 - if 0, the client uses its default keys
        w.write(b); // 1
        return w;
    }

    /**
     * Without any key settings the client has nothing to go back to when its key settings are cancelled, and loses all keys
     */
    // [004CFEC0]
    static EndianWriter getDefaultKeyboard() {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.Keyboard.Id);
        w.write(0); // 0
        return w;
    }

    // [004404A0]
    public static EndianWriter getSkillCast(Player player, int skillID, int level, int direction, int x, int y) {
        EndianWriter w = new EndianWriter(26);
        w.writeShort(PacketOperations.Player_Skill_Attack.Id);
        w.writeShort(0); // 0 - not used by the client
        w.writeShort(player.getId()); // 2
        w.writeShort(skillID); // 4
        w.write(direction); // 6
        w.write(level); // 7
        w.writeShort(x); // 8
        w.writeShort(y); // 10
        w.writeInt(0); // 12
        // the client copies these to its party list if the caster is in it, whatever the map is [004406B1]
        w.writeShort(DynamicStats.limit(player.getHp())); // 16
        w.writeShort(DynamicStats.limit(player.getMaxHp())); // 18
        w.writeShort(DynamicStats.limit(player.getMp())); // 20
        w.writeShort(DynamicStats.limit(player.getMaxMp())); // 22
        return w;
    }

    // [00418C90]
    static EndianWriter getSkillEffect(int targetType, int casterID, int targetID, int skillID, int level,
                                       int x, int y, float walkSpeed, float jumpSpeed) {
        EndianWriter w = new EndianWriter(28);
        w.writeShort(PacketOperations.Skill_Effect.Id);
        w.write(targetType); // 0
        w.writeShort(casterID); // 1
        w.writeShort(targetID); // 3
        w.writeShort(skillID); // 5
        w.write(level); // 7
        w.writeShort(0); // 8
        w.writeShort(x); // 10 - only used if the effect type is 4
        w.writeShort(y); // 12
        w.writeInt(0); // 14
        w.writeFloat(walkSpeed); // 18
        w.writeFloat(jumpSpeed); // 22
        return w;
    }

    static EndianWriter getPlayerSkillEffect(Player caster, Player target, int skillID, int level) {
        return getSkillEffect(TargetPlayer, caster.getId(), target.getId(), skillID, level,
                target.getLocation().getX(), target.getLocation().getY(),
                Skills.getWalkSpeed(target), target.getDynamicStats().getJumpSpeed());
    }

    /**
     * The client answers with Unk0x0063 if the target is the local player
     */
    // [00441440]
    static EndianWriter getSkillEffectEnd(int targetType, int targetID, int skillID, float walkSpeed, float jumpSpeed) {
        EndianWriter w = new EndianWriter(16);
        w.writeShort(PacketOperations.Unk0x0059.Id);
        w.write(targetType); // 0
        w.writeShort(targetID); // 1
        w.write(1); // 3 - amount of skills
        w.writeShort(skillID); // 4
        w.writeFloat(walkSpeed); // 6
        w.writeFloat(jumpSpeed); // 10
        return w;
    }
}
