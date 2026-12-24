package com.izarooni.wkem.event;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.console.Console;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;

/**
 * @author izarooni
 */
public class PlayerChatRequest extends PacketRequest {

    private String text;

    public static EndianWriter getChatText(short playerID, String text) {
        EndianWriter w = new EndianWriter(5 + text.length());
        w.writeShort(PacketOperations.Player_Chat.Id);
        w.write(text.length());
        w.writeShort(playerID);
        w.writeAsciiString(text);
        return w;
    }

    @Override
    public boolean process(EndianReader reader) {
        int length = reader.readByte() & 0xFF;
        reader.readShort(); // the sender's id, which can't be trusted
        text = reader.readAsciiString(length);
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        User user = getUser();
        Player player = user.getPlayer();
        Map map = player.getMap();

        if (Console.handleChat(user, text) || map == null) return;
        // the client puts the name in front of the message, except for actions, which end with 1 [004CF8B0]
        String name = player.getUsername();
        if (!text.startsWith(name + " : ") && !(text.startsWith(name) && text.endsWith("\1"))) {
            text = name + " : " + text;
            if (text.length() > 0xFF) text = text.substring(0, 0xFF);
        }
        map.sendPacket(getChatText((short) player.getId(), text));
    }
}
