package com.izarooni.wkem.feature.console;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Commands which the client handles itself instead of sending them as chat. This happens because the login response
 * tells it that the account is an admin (byte_A8EA10). The client matches them anywhere in the message, so a command
 * such as /levelup or /statpoints arrives here too, and its argument is lost.
 */
// [004F7170]
public class DevCommandRequest extends PacketRequest {

    private byte type;
    private int value;

    static String getCommand(byte type, int value) {
        switch (type) {
            case 1: // /money
                return "zed " + value;
            case 2: // /level
                return "level " + value;
            case 3: // /skill
                return "addskillpoints " + value;
            case 4: // /gomap
                return "map " + value;
            case 5: // /nowmp
                return "mp " + value;
            case 6: // /nowhp
                return "hp " + value;
            case 7: // /statp
                return "setstatpoints " + value;
            case 8: // /witem
                return "item " + value;
            default:
                // /com (11) and /questpass (12) are also sent as chat
                return null;
        }
    }

    @Override
    public boolean process(EndianReader reader) {
        // 5 bytes
        type = reader.readByte(); // 0
        value = reader.readInt(); // 1
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        String command = getCommand(type, value);
        if (command == null) {
            getLogger().info("dev command {} with value {} ignored", type, value);
            return;
        }
        Console.runFromClient(getUser(), command);
    }
}
