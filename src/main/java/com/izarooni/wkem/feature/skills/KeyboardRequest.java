package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Save the key settings: 84 entries of 5 bytes {unknown, type, uint16 id, quick slot} followed by 78 bytes [005E0380]
 */
public class KeyboardRequest extends PacketRequest {

    static final int EntryCount = 84, EntrySize = 5;
    /** value of an entry that isn't a quick slot */
    static final int NoSlot = 16;

    private byte[] keyboard;

    @Override
    public boolean process(EndianReader reader) {
        if (getUser().getPlayer() == null || reader.available() < SkillBook.KeyboardSize) return false;
        keyboard = reader.read(SkillBook.KeyboardSize);
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        SkillBook book = Skills.getBook(player);
        if (SkillBook.hasKeys(keyboard)) book.setKeyboard(keyboard);
        // the client changed its quick slots to these already
        for (int i = 0; i < EntryCount; i++) {
            int o = i * EntrySize, slot = keyboard[o + 4] & 0xFF;
            if (slot == NoSlot || !HotkeyRequest.isSlot(slot)) continue;
            int type = keyboard[o + 1], id = (keyboard[o + 2] & 0xFF) | (keyboard[o + 3] & 0xFF) << 8;
            book.setHotkey(slot, HotkeyRequest.isValid(player, type, id) ? new SkillBook.Hotkey(type, id) : null);
        }
    }
}
