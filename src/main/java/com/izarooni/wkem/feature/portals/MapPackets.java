package com.izarooni.wkem.feature.portals;

import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The packets that move the local player into a map. Four operations share the same steps:
 * <ul>
 *     <li>{@link PacketOperations#Game_Enter} [00446B10] first map after login; creates the local player</li>
 *     <li>{@link PacketOperations#Map_Transfer} [00455320] keeps the local player and only moves it</li>
 *     <li>{@link PacketOperations#Player_Revive} [00440F50] as above and ends the death state</li>
 *     <li>{@link PacketOperations#Channel_Change} [00442760]</li>
 * </ul>
 * The client only stores the lists of steps 2 to 4 and loads the map about half a second after step 5. Until then
 * it queues other packets [00450900], but every one of these four operations with a body of more than 2 bytes
 * empties that queue. Anything sent between the first and the last step is lost.
 */
public class MapPackets {

    // the client stops reading at a packet of 20000 bytes or more, including the 8 byte header [00426C10]
    private static final int MaxBody = 20000 - 1 - 8;
    static final int PlayerSize = 160, NpcSize = 69;
    static final int MaxPlayers = (MaxBody - 14) / PlayerSize;
    static final int MaxNpcs = (MaxBody - 4) / NpcSize;

    private MapPackets() {
    }

    /**
     * "You cannot move." for Map_Transfer, "You cannot teleport." for Player_Revive. The client doesn't send any
     * movement after using a portal until it gets this or step 5 of a Map_Transfer.
     */
    // [00455320] other codes show "Index 60 Error"
    public static EndianWriter getFailed(PacketOperations op) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(op.Id);
        w.write(1);
        return w;
    }

    /**
     * @return every packet needed to put the player in the map, in the order they must be sent
     */
    public static List<EndianWriter> getEnterMap(PacketOperations op, Player player, Map map) {
        // The receiving player must be in the list, it's the only thing that marks the local player as being in the map
        // [0044F650]. Without the mark the client never assigns its attacker id and every attack goes through monsters
        // [00457620] [00454540]. The client ignores its own id in Player_Appear.
        List<Player> players = new ArrayList<>();
        players.add(player);
        map.getPlayers().values().stream().filter(p -> p.getId() != player.getId()).forEach(players::add);
        List<Npc> npcs = map.getNpcs().values().stream().filter(n -> !n.isDead()).collect(Collectors.toList());

        List<EndianWriter> packets = new ArrayList<>(4);
        packets.add(getPlayers(op, player, map, players.subList(0, Math.min(MaxPlayers, players.size()))));
        packets.add(getNpcs(op, npcs.subList(0, Math.min(MaxNpcs, npcs.size()))));
        packets.add(getEmptyList(op, 4)); // items on the ground, 13 bytes each; Map#enter sends them separately
        packets.add(getEmptyList(op, 5)); // summons or pets, 11 bytes each; also starts loading the map

        // individual packets are queued by the client until the map is loaded
        players.stream().skip(MaxPlayers).map(GamePacketCreator::getPlayerAppear).forEach(packets::add);
        npcs.stream().skip(MaxNpcs).map(GamePacketCreator::getNpcAppear).forEach(packets::add);
        return packets;
    }

    private static EndianWriter getPlayers(PacketOperations op, Player player, Map map, List<Player> players) {
        EndianWriter w = new EndianWriter(16 + (players.size() * PlayerSize));
        w.writeShort(op.Id);
        w.write(0); // 0 - error code
        w.write(2); // 1 - step
        if (op != PacketOperations.Game_Enter) { // step 1 of Game_Enter already has these
            w.writeShort(map.getId()); // 2
            w.writeShort(player.getId()); // 4
            w.writeShort(player.getLocation().getX()); // 6
            w.writeShort(player.getLocation().getY()); // 8
            if (op == PacketOperations.Player_Revive) {
                w.writeShort(player.getHp()); // 10
            }
        }
        w.writeShort(players.size());
        for (Player p : players) {
            p.encode(w);
        }
        return w;
    }

    private static EndianWriter getNpcs(PacketOperations op, List<Npc> npcs) {
        EndianWriter w = new EndianWriter(6 + (npcs.size() * NpcSize));
        w.writeShort(op.Id);
        w.write(0); // 0
        w.write(3); // 1
        w.writeShort(npcs.size()); // 2
        for (Npc npc : npcs) {
            npc.encode(w);
        }
        return w;
    }

    private static EndianWriter getEmptyList(PacketOperations op, int step) {
        EndianWriter w = new EndianWriter(6);
        w.writeShort(op.Id);
        w.write(0); // 0
        w.write(step); // 1
        w.writeShort(0); // 2
        return w;
    }
}
