package com.izarooni.wkem.packet.magic;

import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.Vector2D;

import java.util.ArrayList;
import java.util.List;

/**
 * @author izarooni
 */
public class GamePacketCreator {

    private GamePacketCreator() {
    }

    public static EndianWriter getPlayerInfo(Player player) {
        EndianWriter w = new EndianWriter(2000);
        w.writeShort(PacketOperations.Game_Enter.Id);
        w.write(0);
        w.write(1);
        w.writeShort(player.getMapId());

        // 732 bytes
        w.writeShort(player.getId());
        w.writeAsciiString(player.getUsername(), 20);
        w.write(player.getJob());
        w.write(player.getGender());
        w.write(player.getLevel());
        w.writeInt(0); // exp
        w.writeShort(player.getLocation().getX());
        w.writeShort(player.getLocation().getY());
        w.writeShort(player.getHp());
        w.writeShort(player.getMp());
        w.writeShort(1000);
        w.write(0); // job 2
        w.write(0); // job 3
        w.write(0); // job 4
        w.writeLong(player.getZed()); // money
        player.getStorage().get(StorageType.Equipped).encodeItemStats(w, 20);
        player.getStorage().get(StorageType.EquippedCash).encodeItemStats(w, 20);
        w.skip(42);
        player.encodeBasicStats(w);
        player.encodeStats(w);
        player.getStorage().get(StorageType.Equip).encodeInventory(w, 1);
        player.getStorage().get(StorageType.Item).encodeInventory(w, 1);
        w.skip(304);

        w.write(0); // skill_count
//        for (int i = 0; i < skill_count; i++) {
//            w.writeShort(skill_id);
//            w.write(skill_level);
//            w.writeInt(0);
//        }
        byte[] numArray = new byte[]{
                (byte) 2, (byte) 111, (byte) 2, (byte) 1,
                (byte) 2, (byte) 69, (byte) 2, (byte) 2,
                (byte) 2, (byte) 97, (byte) 2, (byte) 3,
                (byte) 2, (byte) 181, (byte) 2, (byte) 4,
                (byte) 1, (byte) 136, (byte) 0, (byte) 5,
                (byte) 1, (byte) 128, (byte) 1, (byte) 6,
                (byte) 1, (byte) 126, (byte) 1, (byte) 7,
                (byte) 2, (byte) 41, (byte) 0};

        w.write(8);
        for (int i = 0; i < 8; ++i) {
            w.write(numArray[i]);
            w.write(numArray[i + 1]);
            w.write(numArray[i + 2]);
            w.write(numArray[i + 3]);
        }
        return w;
    }

    public static EndianWriter getGameEnter() {
        EndianWriter w = new EndianWriter(6);
        w.writeShort(PacketOperations.Game_Enter.Id);
        w.write(0);
        w.write(5);
        w.writeShort(0);
        return w;
    }

    // [0004CF810]
    public static EndianWriter getPlayerViewInfo(Player player) {
        EndianWriter w = new EndianWriter();
        w.writeShort(PacketOperations.Player_ViewInfo.Id);
        w.write(player == null ? 1 : 0);
        if (player != null) {
            // 353 bytes; the client always copies the full struct [00547C40]
            w.writeAsciiString(player.getUsername(), 20); // 0
            w.writeShort(player.getLevel()); // 20
            w.write(player.getJob()); // 22
            w.write(0); // 23 - job 2
            w.write(0); // 24 - job 3
            w.write(0); // 25 - job 4
            w.writeShort(player.getMapId()); // 26
            w.skip(17); // 28 - guild name
            w.write(0); // 45 - unknown, displayed as a number
            w.writeInt(player.getAttraction()); // 46
            w.writeShort(player.getId()); // 50
            w.write(0); // 52 - unknown
            player.getStorage().get(StorageType.Equipped).encodeItemStats(w, 20); // 53 - item ids, 93 - item stats
            player.getStorage().get(StorageType.EquippedCash).encodeItemIDs(w, 20); // 313
        }
        return w;
    }

    /**
     * Players in the first map after login. {@link #getPlayerMapTransfer} can't be used for that: it writes to the local
     * player object [004555D6] and the client doesn't create it until the first map is loaded.
     */
    // [00446B10]
    public static EndianWriter getPlayersInMap(Player player, Map map) {
        List<Player> players = getMapPlayers(player, map);

        EndianWriter w = new EndianWriter(6 + (players.size() * 160));
        w.writeShort(PacketOperations.Game_Enter.Id);
        w.write(0);
        w.write(2);

        w.writeShort(players.size());
        for (Player p : players) {
            p.encode(w);
        }
        return w;
    }

    /**
     * The list must contain the receiving player: it's the only thing that marks the local player as being in the map
     * (dword_96EC28) and the client ignores its own id in {@link #getPlayerAppear}. Without the mark the client never
     * assigns its attacker id (player + 62920) and every attack goes through monsters [00454540].
     */
    private static List<Player> getMapPlayers(Player player, Map map) {
        // the player isn't in the map yet when the list is sent
        List<Player> players = new ArrayList<>();
        players.add(player);
        map.getPlayers().values().stream().filter(p -> p.getId() != player.getId()).forEach(players::add);
        return players;
    }

    public static EndianWriter getPlayerAppear(Player player) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.Player_Appear.Id);
        player.encode(w);
        return w;
    }


    public static EndianWriter getPlayerDisappear(Player player) {
        EndianWriter w = new EndianWriter(6);
        w.writeShort(PacketOperations.Player_Disappear.Id);
        w.writeShort(player.getId());
        w.writeShort(0);
        return w;
    }

    // [00055320]
    public static EndianWriter getPlayerMapTransferFailed() {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.Map_Transfer.Id);
        w.write(4);
        return w;
    }

    /**
     * Only for a player that is already in a map, see {@link #getPlayersInMap}
     */
    // [00455320]
    public static EndianWriter getPlayerMapTransfer(Player player, Map map) {
        List<Player> players = getMapPlayers(player, map);

        EndianWriter w = new EndianWriter(14 + (players.size() * 160));
        w.writeShort(PacketOperations.Map_Transfer.Id);
        w.write(0);
        w.write(2);

        w.writeShort(map.getId());

        w.writeShort(player.getId());
        w.writeShort(player.getLocation().getX());
        w.writeShort(player.getLocation().getY());

        w.writeShort(players.size());
        for (Player p : players) {
            p.encode(w);
        }
        return w;
    }

    // [0004436F0]
    public static EndianWriter getPlayerAttraction(Player player) {
        EndianWriter w = new EndianWriter(13);
        w.writeShort(PacketOperations.Player_RightClick.Id);
        w.write(player == null ? 1 : 0);
        if (player == null) {
            return w;
        }
        w.writeInt(player.getAttraction()); //      dword_99188C
        w.writeInt(0); // another points system? dword_991890
        w.writeShort(player.getLevel());
        return w;
    }

    // [004D83AA]
    public static EndianWriter getPlayerUpdateLocalStats(Player player) {
        EndianWriter w = new EndianWriter(122);
        w.writeShort(PacketOperations.Player_Update_Stats.Id);
        player.encodeBasicStats(w);
        player.encodeStats(w);
        return w;
    }

    public static EndianWriter getRemotePlayerUpdateAvatar(Player player) {
        EndianWriter w = new EndianWriter();
        w.writeShort(PacketOperations.Remote_Player_Update_Avatar.Id);
        w.writeShort(player.getId());
        player.getStorage().get(StorageType.Equipped).encodeItemIDs(w, 20);
        player.getStorage().get(StorageType.EquippedCash).encodeItemIDs(w, 20);
        w.writeFloat(player.getLocation().getX());
        w.writeFloat(player.getLocation().getY());
        return w;
    }

    public static EndianWriter getNpcAppear(Npc npc) {
        EndianWriter w = new EndianWriter(71);
        w.writeShort(PacketOperations.Npc_Appear.Id);
        npc.encode(w);
        return w;
    }

    // [00440990]
    public static EndianWriter getNpcDisappear(int objectID) {
        EndianWriter w = new EndianWriter(4);
        w.writeShort(PacketOperations.Npc_Disappear.Id);
        w.writeShort(objectID);
        // if (objectId >= 500): "%s index - %d value - %d id - %s size - %d"
        return w;
    }

    // [00435660]
    public static EndianWriter getQuestStatus(PacketOperations op, short npcID, short questID, byte status) {
        if (op != PacketOperations.Quest_Complete && op != PacketOperations.Quest_Receive)
            throw new IllegalArgumentException();
        EndianWriter w = new EndianWriter(10);
        w.writeShort(op.Id);
        w.writeShort(npcID);
        w.writeShort(questID);
        w.write(status);
        return w;
    }

    // [0043FF60]
    public static EndianWriter getNpcMove(Npc npc, Vector2D destination) {
        // 20 bytes
        EndianWriter w = new EndianWriter(22);
        w.writeShort(PacketOperations.NPC_Move.Id);
        w.writeShort(npc.getObjectID()); // 0
        w.write(npc.getDirection()); // 2 - left: -1, right: 1, idle: 0 (destination is ignored)
        w.write(0); // 3 - vertical direction
        w.writeShort(npc.getLocation().getX()); // 4
        w.writeShort(npc.getLocation().getY()); // 6 - not used by the client
        w.writeShort(destination.getX()); // 8
        w.writeFloat(npc.getVelocity().x); // 10
        w.writeShort(destination.getY()); // 14
        w.writeShort(npc.getMinX()); // 16
        w.writeShort(npc.getMaxX()); // 18
        return w;
    }

    /**
     * Scrolling notice message
     *
     * @param message text to display
     */
    // [004C8B60]
    public static EndianWriter getNotice(String message) {
        EndianWriter w = new EndianWriter(5 + message.length());
        w.writeShort(PacketOperations.Notice.Id);
        w.write(message.isEmpty() ? 0 : 1); // enable
        w.writeShort(message.isEmpty() ? 0 : (message.length() / 5)); // duration? (dword_7F21B8C = 3600 * n)
        w.writeShort(message.length());
        w.writeAsciiString(message);
        return w;
    }

    /**
     * Scrolling notice message
     *
     * @param message text to display
     */
    // [00441850]
    public static EndianWriter getAdminNotice(String message) {
        EndianWriter w = new EndianWriter(5 + message.length());
        w.writeShort(PacketOperations.Admin_Chat.Id);
        w.write(1);
        w.writeShort(message.length());
        w.writeAsciiString(message);
        return w;
    }

    public static EndianWriter getPlayerHpMp(Player player) {
        EndianWriter w = new EndianWriter();
        w.writeShort(PacketOperations.Player_UpdateHPMP.Id);
        w.writeShort(player.getHp());
        w.writeShort(player.getMp());
        w.writeShort(0); // Fuel
        return w;
    }
}
