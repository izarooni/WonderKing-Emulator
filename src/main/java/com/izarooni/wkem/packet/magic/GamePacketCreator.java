package com.izarooni.wkem.packet.magic;

import com.izarooni.wkem.feature.jobs.ExpTable;
import com.izarooni.wkem.feature.jobs.StatFormula;
import com.izarooni.wkem.feature.skills.SkillPacketCreator;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.util.Vector2D;
import com.izarooni.wkem.server.world.Map;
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

        // 732 bytes [004454C0]
        w.writeShort(player.getId()); // 0
        w.writeAsciiString(player.getUsername(), 20); // 2
        w.write(player.getJob()); // 22
        w.write(player.getGender()); // 23
        w.write(player.getLevel()); // 24
        w.writeFloat(ExpTable.getPercent(player)); // 25 - shown as "%.2f%%"
        w.writeShort(player.getLocation().getX()); // 29
        w.writeShort(player.getLocation().getY()); // 31
        w.writeShort(player.getHp()); // 33
        w.writeShort(player.getMp()); // 35
        w.writeShort(StatFormula.MaxFuel); // 37
        w.write(player.getJob2()); // 39
        w.write(player.getJob3()); // 40
        w.write(player.getJob4()); // 41
        w.writeLong(player.getZed()); // 42 - money, the client reads the lower half
        player.getStorage().get(StorageType.Equipped).encodeItemStats(w, 20); // 50
        player.getStorage().get(StorageType.EquippedCash).encodeItemStats(w, 20); // 310
        SkillPacketCreator.encodeBuffs(w, player); // 570 [00452080]
        player.encodeBasicStats(w); // 612
        player.encodeStats(w); // 624
        Storage equip = player.getStorage().get(StorageType.Equip);
        Storage etc = player.getStorage().get(StorageType.Item);
        // [00446B10] offsets are from the start of the body
        w.write(equip.getBags()); // 736
        w.write(etc.getBags()); // 737
        equip.encodeBags(w); // 738
        etc.encodeBags(w);
        w.write(0); // warehouse bags
        SkillPacketCreator.encodeSkills(w, player);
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
            w.write(player.getJob2()); // 23
            w.write(player.getJob3()); // 24
            w.write(player.getJob4()); // 25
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

    // [00447BE0] 90 bytes
    public static EndianWriter getRemotePlayerUpdateAvatar(Player player) {
        EndianWriter w = new EndianWriter(92);
        w.writeShort(PacketOperations.Remote_Player_Update_Avatar.Id);
        w.writeShort(player.getId()); // 0
        player.getStorage().get(StorageType.Equipped).encodeItemIDs(w, 20); // 2
        player.getStorage().get(StorageType.EquippedCash).encodeItemIDs(w, 20); // 42
        w.writeFloat(player.getDynamicStats().getWalkSpeed()); // 82 - same fields as offsets 62 and 66 of Player_Update_Stats
        w.writeFloat(player.getDynamicStats().getJumpSpeed()); // 86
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
        w.writeShort(StatFormula.MaxFuel); // the same as on login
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
}
