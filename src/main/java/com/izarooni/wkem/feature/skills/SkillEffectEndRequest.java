package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * A buff of the local player ran out or was cancelled. Also the client's answer to the server ending one, so it must not
 * be answered if there's nothing to end [004E1D50]
 */
public class SkillEffectEndRequest extends PacketRequest {

    private int skillID;

    @Override
    public boolean process(EndianReader reader) {
        skillID = reader.readShort() & 0xFFFF;
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        SkillEffects.end(getUser().getPlayer(), skillID);
    }
}
