package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;

/**
 * The friend list, whispers, conversations and the message box. The client has no block list, only the check boxes of
 * the option window, see {@link GameOptions}.
 */
public class FriendsFeature implements Feature {

    @Override
    public void init() throws Exception {
        PacketOperations.Buddy_Request.handler = FriendAddRequest.class;
        PacketOperations.Buddy_Response.handler = FriendAnswerRequest.class;
        PacketOperations.Buddy_Delete.handler = FriendDeleteRequest.class;
        PacketOperations.Unk0x00AB.handler = FriendInfoRequest.class; // 171
        PacketOperations.Player_Whisper.handler = WhisperRequest.class;
        PacketOperations.Talk_To.handler = TalkRequest.class;
        PacketOperations.Game_Options.handler = GameOptionsRequest.class;
        PacketOperations.Mail_List.handler = NoteListRequest.class;
        PacketOperations.Mail_Read.handler = NoteReadRequest.class;
        PacketOperations.Mail_Delete.handler = NoteDeleteRequest.class;
        PacketOperations.Mail_Write.handler = NoteSendRequest.class;

        MapTransfers.onEnter(Friends::moved);

        Commands.register("friend", "[add|remove <player>] - list, add without asking or remove friends", FriendsFeature::runFriendCommand);
        Commands.register("note", "<player> <text> - put a message in a message box, also for yourself", (player, args) -> {
            if (args.length < 2) throw new ArrayIndexOutOfBoundsException();
            String text = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
            int result = Notes.send(player, args[0], new String[]{text});
            return result == NotePackets.Sent ? "Sent" : "Not sent, result " + result;
        });
    }

    @Override
    public String[] migrations() {
        return new String[]{"db/friends.sql"};
    }

    @Override
    public void load(Connection con, Player player) throws SQLException {
        GameOptions.load(con, player);
    }

    @Override
    public void onGameEnter(Player player) {
        GameOptions.send(player);
        Friends.enter(player);
    }

    @Override
    public void onGameLeave(Player player) {
        Friends.leave(player);
    }

    /**
     * On the login server the player may be a character that was only given a name, see PlayerNameCheckRequest
     */
    static boolean isInGame(User user) {
        Player player = user.getPlayer();
        return player != null && Features.getOnlinePlayer(player.getId()) == player;
    }

    /**
     * Call after a character was deleted from the database
     */
    public static void onPlayerDeleted(int playerID) {
        Friends.playerDeleted(playerID);
    }

    private static String runFriendCommand(Player player, String[] args) throws SQLException {
        if (args.length == 0) return Friends.describe(player);
        if (args[0].equalsIgnoreCase("add")) return Friends.befriend(player, args[1]);
        if (!args[0].equalsIgnoreCase("remove")) throw new ArrayIndexOutOfBoundsException();
        int slot = Friends.findSlot(player, args[1]);
        return Friends.delete(player, slot) ? "Removed" : args[1] + " is not your friend";
    }
}
