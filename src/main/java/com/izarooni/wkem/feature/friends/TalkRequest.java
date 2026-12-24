package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.function.BiPredicate;

/**
 * Conversation windows and the chat of the trade window. The clients agree on who talks to whom by themselves.
 */
// [004FE660] [004FF310] [004FF440] [00524F90]
public class TalkRequest extends PacketRequest {

    private static final int TradeWindow = 10; // [004C7710]
    private static final int Conversation = 20;
    private static final int EndConversation = 30;
    private static final int Busy = 40; // the client answers this while it talks to someone else

    private static volatile BiPredicate<Player, Player> trading = (a, b) -> false;

    private String name, text;
    private int kind;

    /**
     * @param trading if two players are trading with each other
     */
    public static void setTrading(BiPredicate<Player, Player> trading) {
        TalkRequest.trading = trading;
    }

    @Override
    public boolean process(EndianReader reader) {
        // 23 bytes and the text
        reader.readByte(); // 0 - always 0
        name = FriendPackets.readName(reader); // 1
        int length = reader.readByte() & 0xFF; // 21
        text = FriendPackets.cleanText(reader.readAsciiString(length), FriendPackets.MaxTextLength); // 22
        kind = reader.readByte(); // 22 + length
        return FriendsFeature.isInGame(getUser());
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        boolean message = kind == TradeWindow || kind == Conversation;
        if (message ? text.isEmpty() : kind != EndConversation && kind != Busy) return;

        Player target = Friends.findOnline(name);
        if (target == player) return;
        // the window is closed for both; if it's open, whispers may be refused, but not the partner's
        if (kind == TradeWindow && (target == null || !trading.test(player, target))) return;
        int result = target == null ? FriendPackets.Offline
                : kind == Conversation && GameOptions.isRefused(target, GameOptions.RefuseWhispers) ? FriendPackets.RefusesWhispers
                : FriendPackets.Delivered;
        if (result != FriendPackets.Delivered) {
            // whoever closes the window doesn't need to know
            if (message) getUser().sendPacket(FriendPackets.getUndelivered(PacketOperations.Talk_To, result, name));
            return;
        }
        EndianWriter w = FriendPackets.getTalk(player.getUsername(), text, kind);
        target.getUser().sendPacket(w);
        // the sender's own window shows a message when it comes back
        if (message) getUser().sendPacket(w);
    }
}
