package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * The client needs the server's time to show how long cash items last
 */
// [00446B10]
public class ServerClockRequest extends PacketRequest {

    @Override
    public boolean process(EndianReader reader) {
        return true;
    }

    @Override
    public void run() {
        getUser().sendPacket(CashPacketCreator.getServerClock());
    }
}
