package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * A message that begins with #, which the client removes [004F7170]
 */
public class PartyChatRequest extends PacketRequest {

    private String text;

    @Override
    public boolean process(EndianReader reader) {
        int length = Math.min(reader.readByte() & 0xFF, reader.available());
        text = reader.readAsciiString(length);
        // the length is that of the message before the # was removed
        int end = text.indexOf('\0');
        if (end >= 0) text = text.substring(0, end);
        return getUser().getPlayer() != null && !text.isEmpty();
    }

    @Override
    public void run() {
        // the client puts the name in front, but could send any
        String name = getUser().getPlayer().getUsername() + " : ";
        Parties.chat(getUser().getPlayer(), text.startsWith(name) ? text : name + text);
    }
}
