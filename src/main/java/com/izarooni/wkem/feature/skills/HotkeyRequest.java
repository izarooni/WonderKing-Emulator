package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * Changes of the quick slots. The client does nothing else with them until it gets an answer.
 */
public abstract class HotkeyRequest extends PacketRequest {

    private final PacketOperations op;

    HotkeyRequest(PacketOperations op) {
        this.op = op;
    }

    static boolean isSlot(int slot) {
        return slot >= 0 && slot < SkillBook.HotkeyCount;
    }

    /**
     * @return if the player has that skill or item
     */
    static boolean isValid(Player player, int type, int id) {
        if (type == SkillBook.HotkeySkill) return Skills.getSkillLevel(player, id) > 0;
        return type == SkillBook.HotkeyItem && player.getStorage().values().stream()
                .anyMatch(s -> s.findItem(i -> i.getId() == (short) id).findAny().isPresent());
    }

    /**
     * @return null to refuse
     */
    abstract EndianWriter change(Player player, SkillBook book);

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        EndianWriter w = change(player, Skills.getBook(player));
        Skills.send(player, w == null ? SkillPacketCreator.getFailed(op) : w);
    }

    // [004C3D60]
    public static class Set extends HotkeyRequest {
        private int slot, id, type;

        public Set() {
            super(PacketOperations.Equip_Arrows);
        }

        @Override
        public boolean process(EndianReader reader) {
            slot = reader.readByte(); // 0
            id = reader.readShort() & 0xFFFF; // 1
            type = reader.readByte(); // 3
            return true;
        }

        @Override
        EndianWriter change(Player player, SkillBook book) {
            if (!isSlot(slot) || !isValid(player, type, id)) return null;
            SkillBook.Hotkey hotkey = new SkillBook.Hotkey(type, id);
            book.setHotkey(slot, hotkey);
            return SkillPacketCreator.getHotkeySet(slot, hotkey);
        }
    }

    // [004C3E40]
    public static class Clear extends HotkeyRequest {
        private int slot;

        public Clear() {
            super(PacketOperations.Unequip_Arrows);
        }

        @Override
        public boolean process(EndianReader reader) {
            slot = reader.readByte(); // 0
            return true;
        }

        @Override
        EndianWriter change(Player player, SkillBook book) {
            if (!isSlot(slot)) return null;
            book.setHotkey(slot, null);
            return SkillPacketCreator.getHotkeyCleared(slot);
        }
    }

    // [004C3F10]
    public static class Swap extends HotkeyRequest {
        private int src, id, type, dst;

        public Swap() {
            super(PacketOperations.Unk0x0046);
        }

        @Override
        public boolean process(EndianReader reader) {
            src = reader.readByte(); // 0
            id = reader.readShort() & 0xFFFF; // 1
            type = reader.readByte(); // 3
            dst = reader.readByte(); // 4
            return true;
        }

        @Override
        EndianWriter change(Player player, SkillBook book) {
            if (!isSlot(src) || !isSlot(dst) || !book.swapHotkeys(src, type, id, dst)) return null;
            return SkillPacketCreator.getHotkeysSwapped(src, book.getHotkey(src), dst, book.getHotkey(dst));
        }
    }
}
