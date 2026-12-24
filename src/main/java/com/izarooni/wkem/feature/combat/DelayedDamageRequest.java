package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Sent instead of {@link DamageRequest} for skills with a hit delay. The delay is not used here: the attacker's
 * client has already lowered the HP.
 * <p>
 * [004E2710]
 */
public class DelayedDamageRequest extends DamageRequest {

    @Override
    public boolean process(EndianReader reader) {
        // 35 bytes: the same 29 bytes, 29 - int delay, 33 - short
        return reader.available() >= 35 && super.process(reader);
    }
}
