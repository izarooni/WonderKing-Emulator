package com.izarooni.wkem.event;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.server.world.Map;

import java.util.Random;

/**
 * @author izarooni
 */
public class PlayerChatRequest extends PacketRequest {

    private short playerID;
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
        byte length = reader.readByte();
        playerID = reader.readShort();
        text = reader.readAsciiString(length);
        return true;
    }

    @Override
    public void run() {
        User user = getUser();
        Channel ch = user.getChannel();
        Player player = user.getPlayer();
        Map map = player.getMap();

        String cmd = text.split(" : ")[1];
        String[] args = cmd.split(" ");
        if (cmd.startsWith("/m")) {
            if (args.length == 2) {
                int mapID = Integer.parseInt(args[1]);
                map = ch.getMap(mapID);
                if (map != null) {
                    map.addEntity(player);
                }
            } else user.sendPacket(getChatText(playerID, "Syntax: /m <#>"));
        } else if (cmd.equalsIgnoreCase("/whereami")) {
            user.sendPacket(getChatText(playerID, String.format("You are in map: '%s'", map.getTemplate().name)));
            for (Npc npc : map.getNpcs().values()) {
                user.sendPacket(getChatText(playerID, npc.getTemplate().toString()));
            }
        } else if (cmd.equalsIgnoreCase("/reloadmap")) {
            Map newMap = new Map(player.getMapId()), oldMap = ch.replaceMap(newMap);
            oldMap.getPlayers().values().forEach(newMap::addEntity);
            oldMap.dispose();
        } else if (cmd.startsWith("/test")) {
            EndianWriter w = new EndianWriter();
            w.writeShort(320);
            w.write(0);
            w.write(1);
            w.writeShort(playerID);
            user.sendPacket(w);
        } else {
            map.sendPacket(getChatText(playerID, text));
        }
    }
}
